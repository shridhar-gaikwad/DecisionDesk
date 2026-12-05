package com.decisiondesk.knowledge.application;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Locale;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.encryption.InvalidPasswordException;
import org.springframework.stereotype.Component;

import com.decisiondesk.common.web.ApiException;
import com.decisiondesk.common.web.ErrorCode;
import com.decisiondesk.config.DecisionDeskProperties;

/**
 * Checks an upload before anything is stored (brief limits: 10 MB, 20 pages).
 * Order: cheap checks first (name, size, magic bytes), then a real parse with PDFBox.
 */
@Component
public class PdfValidator {

    private static final byte[] PDF_MAGIC = "%PDF-".getBytes(StandardCharsets.US_ASCII);
    private static final int MAGIC_SEARCH_WINDOW = 1024;

    private final long maxBytes;
    private final int maxPages;

    public PdfValidator(DecisionDeskProperties properties) {
        this.maxBytes = properties.knowledge().maxFileSize().toBytes();
        this.maxPages = properties.knowledge().maxPagesPerDocument();
    }

    /** Returns the page count of a valid PDF, or throws an ApiException with a user-facing message. */
    public int validate(String filename, byte[] content) {
        if (filename == null || !filename.toLowerCase(Locale.ROOT).endsWith(".pdf")) {
            throw new ApiException(ErrorCode.UNSUPPORTED_FILE_TYPE, "Only PDF files can be uploaded.");
        }
        if (content.length == 0) {
            throw new ApiException(ErrorCode.PDF_EMPTY, "The file is empty.");
        }
        if (content.length > maxBytes) {
            throw new ApiException(ErrorCode.PDF_SIZE_LIMIT_EXCEEDED,
                    filename + " is " + megabytes(content.length) + " MB; the limit is " + megabytes(maxBytes) + " MB.");
        }
        if (!startsLikePdf(content)) {
            throw new ApiException(ErrorCode.UNSUPPORTED_FILE_TYPE, filename + " is not a PDF file.");
        }
        // A PDF that needs a password to open fails to load (InvalidPasswordException). One with only an owner
        // password (copy/print restrictions, opens without a password) loads and its text can be read: accept it.
        try (PDDocument pdf = Loader.loadPDF(content)) {
            int pages = pdf.getNumberOfPages();
            if (pages == 0) {
                throw new ApiException(ErrorCode.PDF_EMPTY, filename + " has no pages.");
            }
            if (pages > maxPages) {
                throw new ApiException(ErrorCode.PDF_PAGE_LIMIT_EXCEEDED,
                        filename + " has " + pages + " pages; the limit is " + maxPages + ".");
            }
            return pages;
        } catch (InvalidPasswordException ex) {
            throw new ApiException(ErrorCode.PDF_ENCRYPTED,
                    filename + " is password-protected. Remove the password and upload it again.");
        } catch (IOException ex) {
            throw new ApiException(ErrorCode.PDF_INVALID, filename + " isn't a readable PDF (it may be damaged).");
        }
    }

    /** "%PDF-" must appear near the start; a renamed .exe or .txt fails here. */
    private static boolean startsLikePdf(byte[] content) {
        int limit = Math.min(content.length, MAGIC_SEARCH_WINDOW) - PDF_MAGIC.length;
        for (int start = 0; start <= limit; start++) {
            boolean match = true;
            for (int i = 0; i < PDF_MAGIC.length; i++) {
                if (content[start + i] != PDF_MAGIC[i]) {
                    match = false;
                    break;
                }
            }
            if (match) {
                return true;
            }
        }
        return false;
    }

    private static String megabytes(long bytes) {
        return String.format(Locale.ROOT, "%.1f", bytes / (1024.0 * 1024.0));
    }
}
