package com.talentpipe.common.util;

import com.talentpipe.common.storage.CanonicalMediaType;

/**
 * Strategy interface for pure binary content verification of uploaded files.
 * Never trusts client-supplied Content-Type headers or filenames.
 */
public interface FileContentInspector {

    CanonicalMediaType inspect(byte[] content, String originalFilename);
}
