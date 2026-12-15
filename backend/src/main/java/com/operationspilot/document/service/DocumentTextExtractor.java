package com.operationspilot.document.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.InflaterInputStream;

@Service
public class DocumentTextExtractor {

    private static final Logger log = LoggerFactory.getLogger(DocumentTextExtractor.class);
    private static final long MAX_DECOMPRESSED_BYTES = 16L * 1024 * 1024;

    private static final Pattern STREAM_PATTERN = Pattern.compile("stream\\r?\\n(.*?)\\r?\\nendstream", Pattern.DOTALL);
    private static final Pattern TEXT_BLOCK_PATTERN = Pattern.compile("\\(((?:\\\\.|[^\\\\)])*)\\)\\s*(?:Tj|'|\\\")|\\[(.*?)\\]\\s*TJ", Pattern.DOTALL);
    private static final Pattern ARRAY_STRING_PATTERN = Pattern.compile("\\(((?:\\\\.|[^\\\\)])*)\\)");
    private static final Pattern PAGE_COUNT_PATTERN = Pattern.compile("/Type\\s*/Page\\b");

    public ExtractedDocumentText extract(Path filePath) {
        long startTime = System.currentTimeMillis();
        try {
            byte[] fileBytes = Files.readAllBytes(filePath);
            String rawContent = new String(fileBytes, StandardCharsets.ISO_8859_1);

            int pageCount = 0;
            Matcher pageMatcher = PAGE_COUNT_PATTERN.matcher(rawContent);
            while (pageMatcher.find()) {
                pageCount++;
            }
            if (pageCount == 0) {
                pageCount = 1;
            }

            StringBuilder extractedText = new StringBuilder();
            long remainingDecompressedBytes = MAX_DECOMPRESSED_BYTES;
            boolean decompressionLimitExceeded = false;

            // 1. Look for text in uncompressed or decompressed streams
            Matcher streamMatcher = STREAM_PATTERN.matcher(rawContent);
            while (streamMatcher.find() && remainingDecompressedBytes > 0) {
                String streamData = streamMatcher.group(1);
                byte[] streamBytes = streamData.getBytes(StandardCharsets.ISO_8859_1);

                // Try FlateDecode decompress
                DecompressionResult decompressed = decompressStream(streamBytes, remainingDecompressedBytes);
                String textCandidate;
                if (decompressed == null) {
                    textCandidate = streamData;
                } else if (decompressed.limitExceeded()) {
                    decompressionLimitExceeded = true;
                    break;
                } else {
                    remainingDecompressedBytes -= decompressed.byteCount();
                    textCandidate = decompressed.content();
                }

                extractTextFromStream(textCandidate, extractedText);
            }

            // 2. If nothing extracted via streams, search directly in document
            if (extractedText.length() < 10) {
                extractTextFromStream(rawContent, extractedText);
            }

            long durationMs = System.currentTimeMillis() - startTime;
            String text = extractedText.toString().trim();
            boolean success = !text.isBlank() && !decompressionLimitExceeded;
            String error = decompressionLimitExceeded
                    ? "PDF decompressed content exceeds the 16 MB extraction limit"
                    : null;

            log.info("Document extraction completed: bytes={}, pages={}, textLength={}, durationMs={}",
                    fileBytes.length, pageCount, text.length(), durationMs);

            return new ExtractedDocumentText(text, pageCount, success, durationMs, error);

        } catch (Exception ex) {
            long durationMs = System.currentTimeMillis() - startTime;
            log.error("Failed to extract document text: {}", ex.getMessage(), ex);
            return new ExtractedDocumentText("", 0, false, durationMs, ex.getMessage());
        }
    }

    private void extractTextFromStream(String content, StringBuilder sb) {
        Matcher matcher = TEXT_BLOCK_PATTERN.matcher(content);
        while (matcher.find()) {
            if (matcher.group(1) != null) {
                String cleaned = cleanPdfString(matcher.group(1));
                if (!cleaned.isEmpty()) {
                    sb.append(cleaned).append('\n');
                }
            } else if (matcher.group(2) != null) {
                String arrayContent = matcher.group(2);
                Matcher innerMatcher = ARRAY_STRING_PATTERN.matcher(arrayContent);
                StringBuilder segment = new StringBuilder();
                while (innerMatcher.find()) {
                    segment.append(cleanPdfString(innerMatcher.group(1)));
                }
                if (!segment.isEmpty()) {
                    sb.append(segment).append('\n');
                }
            }
        }
    }

    private String cleanPdfString(String str) {
        if (str == null || str.isEmpty() || str.indexOf('\\') < 0) {
            return str;
        }
        StringBuilder out = new StringBuilder(str.length());
        for (int i = 0; i < str.length(); i++) {
            char c = str.charAt(i);
            if (c == '\\' && i + 1 < str.length()) {
                char next = str.charAt(i + 1);
                switch (next) {
                    case 'n' -> { out.append('\n'); i++; }
                    case 'r' -> { out.append('\r'); i++; }
                    case 't' -> { out.append('\t'); i++; }
                    case 'b' -> { out.append('\b'); i++; }
                    case 'f' -> { out.append('\f'); i++; }
                    case '(', ')', '\\' -> { out.append(next); i++; }
                    case '\r' -> {
                        i++;
                        if (i + 1 < str.length() && str.charAt(i + 1) == '\n') i++;
                    }
                    case '\n' -> i++;
                    default -> out.append(next);
                }
            } else {
                out.append(c);
            }
        }
        return out.toString();
    }

    private DecompressionResult decompressStream(byte[] compressedBytes, long maxBytes) {
        try (ByteArrayInputStream bais = new ByteArrayInputStream(compressedBytes);
             InflaterInputStream inflater = new InflaterInputStream(bais);
             ByteArrayOutputStream baos = new ByteArrayOutputStream()) {

            byte[] buffer = new byte[1024];
            long totalBytes = 0;
            int len;
            while ((len = inflater.read(buffer)) > 0) {
                if (totalBytes + len > maxBytes) {
                    return new DecompressionResult("", maxBytes, true);
                }
                baos.write(buffer, 0, len);
                totalBytes += len;
            }
            return new DecompressionResult(baos.toString(StandardCharsets.ISO_8859_1), totalBytes, false);
        } catch (IOException e) {
            return null; // Not a flate stream or corrupted
        }
    }

    private record DecompressionResult(String content, long byteCount, boolean limitExceeded) {}

    public static class ExtractedDocumentText {
        private final String text;
        private final int pageCount;
        private final boolean success;
        private final long durationMs;
        private final String error;

        public ExtractedDocumentText(String text, int pageCount, boolean success, long durationMs, String error) {
            this.text = text;
            this.pageCount = pageCount;
            this.success = success;
            this.durationMs = durationMs;
            this.error = error;
        }

        public String getText() {
            return text;
        }

        public int getPageCount() {
            return pageCount;
        }

        public boolean isSuccess() {
            return success;
        }

        public long getDurationMs() {
            return durationMs;
        }

        public String getError() {
            return error;
        }
    }
}
