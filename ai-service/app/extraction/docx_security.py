import io
import zipfile
from urllib.parse import urlsplit
from xml.etree import ElementTree as ET

from app.exceptions import ExtractionError
from app.extraction.limits import ExtractionLimits

_REQUIRED_PARTS = frozenset({"[Content_Types].xml", "word/document.xml"})
_FORBIDDEN_PARTS = frozenset({"word/vbaProject.bin"})
_FORBIDDEN_PREFIXES = ("word/embeddings/",)
_READ_CHUNK_BYTES = 64 * 1024
_XML_SUFFIXES = (".xml", ".rels")
_UNSAFE_DECLARATION_MARKERS = (b"<!DOCTYPE", b"<!ENTITY")
_HYPERLINK_REL_TYPE = (
    "http://schemas.openxmlformats.org/officeDocument/2006/relationships/hyperlink"
)
_ALLOWED_LINK_SCHEMES = frozenset({"http", "https", "mailto"})


class DocxRelationshipPolicy:
    """Strict allowlist validating OOXML .rels entries against external-resource attacks.

    Valid resumes commonly contain clickable email, LinkedIn, GitHub, and portfolio links
    stored as TargetMode="External". Only hyperlink relationships using http, https, or
    mailto schemes are allowed; external templates, OLE objects, frames, and images remain
    strictly blocked.
    """

    def validate_rels_bytes(self, data: bytes) -> None:
        try:
            root = ET.fromstring(data)
        except ET.ParseError as exc:
            raise ExtractionError("Malformed OOXML relationship XML") from exc

        for elem in root.iter():
            local_name = elem.tag.rsplit("}", 1)[-1]
            if local_name != "Relationship":
                continue
            target_mode = (elem.attrib.get("TargetMode") or "").strip()
            if target_mode.casefold() != "external":
                continue
            rel_type = (elem.attrib.get("Type") or "").strip()
            target = (elem.attrib.get("Target") or "").strip()
            if not self._is_safe_external_hyperlink(rel_type, target):
                raise ExtractionError("Unsafe external relationship in DOCX archive")

    @staticmethod
    def _is_safe_external_hyperlink(rel_type: str, target: str) -> bool:
        if rel_type != _HYPERLINK_REL_TYPE or not target:
            return False
        if any(ord(ch) < 32 or ch.isspace() for ch in target):
            return False
        parsed = urlsplit(target)
        scheme = parsed.scheme.casefold()
        if scheme not in _ALLOWED_LINK_SCHEMES:
            return False
        if scheme in {"http", "https"}:
            return bool(parsed.netloc)
        # mailto: requires a non-empty recipient path
        return bool(parsed.path)


class DocxArchiveValidator:
    """Stream-verifies DOCX ZIP entries and XML safety before python-docx parsing."""

    def __init__(
        self,
        limits: ExtractionLimits | None = None,
        relationship_policy: DocxRelationshipPolicy | None = None,
    ):
        self._limits = limits or ExtractionLimits()
        self._relationship_policy = relationship_policy or DocxRelationshipPolicy()

    def validate(self, data: bytes) -> None:
        """Verify entry metadata, decompression bounds, declarations, and .rels allowlist."""
        try:
            with zipfile.ZipFile(io.BytesIO(data)) as archive:
                infos = archive.infolist()
                self._check_entry_metadata(infos)
                self._stream_verify_entries(archive, infos)
        except zipfile.BadZipFile as exc:
            raise ExtractionError("Corrupt DOCX archive") from exc

    def _check_entry_metadata(self, infos: list[zipfile.ZipInfo]) -> None:
        if len(infos) > self._limits.max_docx_entries:
            raise ExtractionError("DOCX archive entry count exceeds limit")
        names = {info.filename for info in infos}
        if not _REQUIRED_PARTS.issubset(names):
            raise ExtractionError("Archive is missing required OOXML parts")
        if names.intersection(_FORBIDDEN_PARTS):
            raise ExtractionError("Macro-enabled DOCX documents are not permitted")
        if any(name.startswith(_FORBIDDEN_PREFIXES) for name in names):
            raise ExtractionError("Embedded objects in DOCX documents are not permitted")
        if len(names) != len(infos):
            raise ExtractionError("Duplicate entries detected in DOCX archive")

    def _stream_verify_entries(
        self, archive: zipfile.ZipFile, infos: list[zipfile.ZipInfo]
    ) -> None:
        total_actual = 0
        for info in infos:
            entry_actual = self._read_and_check_entry(archive, info)
            total_actual += entry_actual
            if total_actual > self._limits.max_docx_uncompressed_bytes:
                raise ExtractionError("DOCX uncompressed size exceeds limit")

    def _read_and_check_entry(self, archive: zipfile.ZipFile, info: zipfile.ZipInfo) -> int:
        lower_name = info.filename.lower()
        is_xml = lower_name.endswith(_XML_SUFFIXES)
        is_rels = lower_name.endswith(".rels")
        actual_size = 0
        tail = b""
        rels_chunks: list[bytes] = []

        with archive.open(info, "r") as stream:
            while chunk := stream.read(_READ_CHUNK_BYTES):
                actual_size += len(chunk)
                if actual_size > self._limits.max_docx_entry_bytes:
                    raise ExtractionError("DOCX entry size exceeds limit")
                if is_xml:
                    window = tail + chunk
                    self._check_unsafe_declarations(window)
                    tail = window[-32:]
                if is_rels:
                    rels_chunks.append(chunk)

        compressed = max(info.compress_size, 1)
        if (
            actual_size > 1024
            and (actual_size / compressed) > self._limits.max_docx_compression_ratio
        ):
            raise ExtractionError("DOCX compression ratio exceeds limit")
        if is_rels and rels_chunks:
            self._relationship_policy.validate_rels_bytes(b"".join(rels_chunks))
        return actual_size

    @staticmethod
    def _check_unsafe_declarations(data: bytes) -> None:
        upper = data.upper()
        for marker in _UNSAFE_DECLARATION_MARKERS:
            if marker.upper() in upper:
                raise ExtractionError("Unsafe XML construct detected in DOCX archive")
