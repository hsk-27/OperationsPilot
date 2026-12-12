package com.operationspilot.document;

import com.operationspilot.document.service.DocumentTextExtractor;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.zip.DeflaterOutputStream;

import static org.assertj.core.api.Assertions.assertThat;

class DocumentTextExtractorTest {

    @TempDir
    Path tempDir;

    @Test
    void rejectsPdfStreamsThatExceedTheDecompressionLimit() throws IOException {
        byte[] compressedContent;
        try (ByteArrayOutputStream compressed = new ByteArrayOutputStream();
             DeflaterOutputStream deflater = new DeflaterOutputStream(compressed)) {
            byte[] block = new byte[8192];
            Arrays.fill(block, (byte) 'x');
            long remaining = 16L * 1024 * 1024 + 1;
            while (remaining > 0) {
                int blockLength = (int) Math.min(block.length, remaining);
                deflater.write(block, 0, blockLength);
                remaining -= blockLength;
            }
            deflater.finish();
            compressedContent = compressed.toByteArray();
        }

        ByteArrayOutputStream pdf = new ByteArrayOutputStream();
        pdf.write("%PDF-1.4\nstream\n".getBytes(StandardCharsets.ISO_8859_1));
        pdf.write(compressedContent);
        pdf.write("\nendstream\n%%EOF".getBytes(StandardCharsets.ISO_8859_1));
        Path file = tempDir.resolve("oversized-stream.pdf");
        Files.write(file, pdf.toByteArray());

        DocumentTextExtractor.ExtractedDocumentText extracted = new DocumentTextExtractor().extract(file);

        assertThat(extracted.isSuccess()).isFalse();
        assertThat(extracted.getError()).contains("16 MB extraction limit");
    }
}
