package com.loomai.control.requirement;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.apache.poi.xwpf.usermodel.XWPFParagraph;
import org.springframework.stereotype.Component;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/** FR-01-02 parser: cite PDF pages, DOCX paragraphs and TXT lines without running scripts. */
@Component
public class AttachmentParser {
    private static final int MAX_SEGMENTS = 500;

    public List<RequirementAttachment.Segment> parse(String extension, byte[] bytes) throws Exception {
        List<RequirementAttachment.Segment> segments = switch (extension) {
            case "pdf" -> pdf(bytes);
            case "docx" -> docx(bytes);
            case "txt" -> txt(bytes);
            default -> throw new IllegalArgumentException("Unsupported attachment extension: " + extension);
        };
        if (segments.isEmpty()) throw new IllegalArgumentException("No extractable text found in the document");
        return segments;
    }

    private List<RequirementAttachment.Segment> pdf(byte[] bytes) throws Exception {
        List<RequirementAttachment.Segment> result = new ArrayList<>();
        try (PDDocument document = Loader.loadPDF(bytes)) {
            for (int page = 1; page <= document.getNumberOfPages() && result.size() < MAX_SEGMENTS; page++) {
                PDFTextStripper stripper = new PDFTextStripper();
                stripper.setStartPage(page);
                stripper.setEndPage(page);
                add(result, "page:" + page, stripper.getText(document));
            }
        }
        return result;
    }

    private List<RequirementAttachment.Segment> docx(byte[] bytes) throws Exception {
        List<RequirementAttachment.Segment> result = new ArrayList<>();
        try (XWPFDocument document = new XWPFDocument(new ByteArrayInputStream(bytes))) {
            int paragraph = 0;
            for (XWPFParagraph p : document.getParagraphs()) {
                paragraph++;
                add(result, "paragraph:" + paragraph, p.getText());
                if (result.size() >= MAX_SEGMENTS) break;
            }
        }
        return result;
    }

    private List<RequirementAttachment.Segment> txt(byte[] bytes) {
        List<RequirementAttachment.Segment> result = new ArrayList<>();
        String text = new String(bytes, StandardCharsets.UTF_8);
        if (text.startsWith("\uFEFF")) text = text.substring(1);
        String[] lines = text.split("\\R", -1);
        for (int i = 0; i < lines.length && result.size() < MAX_SEGMENTS; i++) {
            add(result, "line:" + (i + 1), lines[i]);
        }
        return result;
    }

    private void add(List<RequirementAttachment.Segment> result, String locator, String raw) {
        if (raw == null) return;
        String text = raw.strip();
        if (text.isBlank()) return;
        if (text.length() > 4000) text = text.substring(0, 3999) + "…";
        result.add(new RequirementAttachment.Segment(locator, text));
    }
}
