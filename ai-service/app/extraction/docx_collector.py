import contextlib
import io
import zipfile
from collections.abc import Iterable
from xml.etree import ElementTree as ET

from docx.document import Document

_W_NS = "http://schemas.openxmlformats.org/wordprocessingml/2006/main"
_MC_NS = "http://schemas.openxmlformats.org/markup-compatibility/2006"

_W_P = f"{{{_W_NS}}}p"
_W_T = f"{{{_W_NS}}}t"
_W_TAB = f"{{{_W_NS}}}tab"
_W_BR = f"{{{_W_NS}}}br"
_W_CR = f"{{{_W_NS}}}cr"
_W_TBL = f"{{{_W_NS}}}tbl"
_W_TR = f"{{{_W_NS}}}tr"
_W_TC = f"{{{_W_NS}}}tc"
_W_SDT = f"{{{_W_NS}}}sdt"
_W_SDT_CONTENT = f"{{{_W_NS}}}sdtContent"
_W_TXBX_CONTENT = f"{{{_W_NS}}}txbxContent"
_MC_ALT_CONTENT = f"{{{_MC_NS}}}AlternateContent"
_MC_CHOICE = f"{{{_MC_NS}}}Choice"
_MC_FALLBACK = f"{{{_MC_NS}}}Fallback"


class DocxXmlCollector:
    """Composite OOXML walker extracting body, headers, footers, SDTs, text boxes, and tables."""

    def collect(self, document: Document) -> list[str]:
        """Return ordered text lines from all visible resume regions without duplicates."""
        lines: list[str] = []
        seen_header_footer: set[str] = set()
        seen_elements: set[object] = set()
        odd_and_even = bool(getattr(document.settings, "odd_and_even_pages_header_footer", False))

        for section in document.sections:
            for part in self._section_headers(section, odd_and_even):
                self._collect_unique_lines(part._element, seen_header_footer, seen_elements, lines)

        lines.extend(self._walk_children(document.element.body, seen_elements))

        for section in document.sections:
            for part in self._section_footers(section, odd_and_even):
                self._collect_unique_lines(part._element, seen_header_footer, seen_elements, lines)

        return lines

    @staticmethod
    def read_page_count(data: bytes, fallback_sections: int) -> tuple[int, bool]:
        """Read cached page count from docProps/app.xml; return (count, is_estimated)."""
        with (
            contextlib.suppress(zipfile.BadZipFile, ET.ParseError, ValueError),
            zipfile.ZipFile(io.BytesIO(data)) as archive,
        ):
            if "docProps/app.xml" in archive.namelist():
                root = ET.fromstring(archive.read("docProps/app.xml"))
                for elem in root.iter():
                    if elem.tag.rsplit("}", 1)[-1] == "Pages" and elem.text:
                        parsed = int(elem.text.strip())
                        if parsed > 0:
                            return parsed, False
        return max(fallback_sections, 1), True

    @staticmethod
    def _section_headers(section, odd_and_even: bool) -> list:
        parts = []
        if section.different_first_page_header_footer:
            parts.append(section.first_page_header)
        parts.append(section.header)
        if odd_and_even:
            parts.append(section.even_page_header)
        return parts

    @staticmethod
    def _section_footers(section, odd_and_even: bool) -> list:
        parts = []
        if section.different_first_page_header_footer:
            parts.append(section.first_page_footer)
        parts.append(section.footer)
        if odd_and_even:
            parts.append(section.even_page_footer)
        return parts

    def _collect_unique_lines(
        self, root_element, seen_lines: set[str], seen_elements: set[object], out: list[str]
    ) -> None:
        for line in self._walk_children(root_element, seen_elements):
            if line not in seen_lines:
                seen_lines.add(line)
                out.append(line)

    def _walk_children(self, parent, seen_elements: set[object]) -> Iterable[str]:
        for child in parent:
            yield from self._walk_node(child, seen_elements)

    def _walk_node(self, node, seen_elements: set[object]) -> Iterable[str]:
        if node in seen_elements:
            return
        seen_elements.add(node)

        tag = node.tag
        if tag == _W_P:
            # Extract paragraph text AND any nested text boxes / AlternateContent inside runs.
            text = self._extract_paragraph_text(node)
            if text:
                yield text
            yield from self._extract_embedded_textboxes(node, seen_elements)
        elif tag == _W_TBL:
            yield from self._extract_table(node, seen_elements)
        elif tag == _W_SDT:
            sdt_content = node.find(_W_SDT_CONTENT)
            if sdt_content is not None:
                yield from self._walk_children(sdt_content, seen_elements)
        elif tag == _MC_ALT_CONTENT:
            yield from self._extract_alternate_content(node, seen_elements)
        elif tag == _W_TXBX_CONTENT:
            yield from self._walk_children(node, seen_elements)
        else:
            yield from self._walk_children(node, seen_elements)

    def _extract_embedded_textboxes(
        self, paragraph_node, seen_elements: set[object]
    ) -> Iterable[str]:
        for child in paragraph_node:
            if child.tag == _MC_ALT_CONTENT:
                yield from self._extract_alternate_content(child, seen_elements)
            elif child.tag == _W_TXBX_CONTENT:
                yield from self._walk_node(child, seen_elements)
            elif child.tag != _W_P:
                yield from self._extract_embedded_textboxes(child, seen_elements)

    def _extract_alternate_content(self, node, seen_elements: set[object]) -> Iterable[str]:
        """Prefer mc:Choice over mc:Fallback so Word text boxes are never extracted twice."""
        choice = node.find(_MC_CHOICE)
        target = choice if choice is not None else node.find(_MC_FALLBACK)
        if target is not None:
            yield from self._walk_children(target, seen_elements)

    def _iter_tag_unwrapping_sdt(self, parent, target_tag: str) -> Iterable:
        for child in parent:
            if child.tag == target_tag:
                yield child
            elif child.tag == _W_SDT:
                sdt_content = child.find(_W_SDT_CONTENT)
                if sdt_content is not None:
                    yield from self._iter_tag_unwrapping_sdt(sdt_content, target_tag)

    def _extract_table(self, table_node, seen_elements: set[object]) -> Iterable[str]:
        for row in self._iter_tag_unwrapping_sdt(table_node, _W_TR):
            row_cells: list[str] = []
            nested_lines: list[str] = []
            for tc in self._iter_tag_unwrapping_sdt(row, _W_TC):
                if tc in seen_elements:
                    continue
                seen_elements.add(tc)
                cell_parts: list[str] = []
                for child in tc:
                    if child.tag == _W_TBL:
                        nested_lines.extend(self._extract_table(child, seen_elements))
                    else:
                        cell_parts.extend(self._walk_node(child, seen_elements))
                joined_cell = "\n".join(part for part in cell_parts if part)
                if joined_cell:
                    row_cells.append(joined_cell)
            if row_cells:
                yield " | ".join(row_cells)
            yield from nested_lines

    def _extract_paragraph_text(self, paragraph_node) -> str:
        """Read run text, tabs, line breaks, and inline hyperlinks, skipping textbox subtrees."""
        chunks: list[str] = []
        self._append_inline_text(paragraph_node, chunks)
        return "".join(chunks).strip()

    def _append_inline_text(self, node, chunks: list[str]) -> None:
        for child in node:
            tag = child.tag
            if tag in {_W_TXBX_CONTENT, _MC_ALT_CONTENT}:
                continue
            if tag == _W_T and child.text:
                chunks.append(child.text)
            elif tag == _W_TAB:
                chunks.append(" ")
            elif tag in {_W_BR, _W_CR}:
                chunks.append("\n")
            else:
                self._append_inline_text(child, chunks)
