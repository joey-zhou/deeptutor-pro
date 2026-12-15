package io.github.joeyzhou.deeptutor.courseware;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.pdfbox.text.TextPosition;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.regex.Pattern;

/**
 * 纯 Apache-2.0（Apache PDFBox 3.x）PDF 逐页文本与 BBox 坐标提取器。
 * 坐标系以页面左上角为原点，归一化坐标直接对齐前端 PDF.js 画布高亮叠加层。
 */
@Component
public class PdfBoxCoordinateExtractor {

    private static final double BOX_PADDING_PT = 2.0;
    private static final int MAX_PARAGRAPH_CHARS = 520;
    private static final Pattern HEADING_PREFIX = Pattern.compile(
            "^(第[一二三四五六七八九十0-9]+[章节讲节]|例题?\\s*[0-9一二三四五]+|习题\\s*[0-9]+|定理\\s*[0-9]*|公式\\s*[0-9]*|"
                    + "Chapter\\s+\\d+|Section\\s+\\d+|Example\\s+\\d+|Theorem\\s+\\d+|\\d+(\\.\\d+)*[、.\\s]+).*");

    public ExtractionResult extract(byte[] pdfBytes) throws IOException {
        try (PDDocument document = Loader.loadPDF(pdfBytes)) {
            int pageCount = document.getNumberOfPages();
            List<ExtractedBox> allBoxes = new ArrayList<>();
            for (int pageNo = 1; pageNo <= pageCount; pageNo++) {
                PDPage page = document.getPage(pageNo - 1);
                PDRectangle mediaBox = page.getCropBox() != null ? page.getCropBox() : page.getMediaBox();
                double pageWidth = mediaBox.getWidth();
                double pageHeight = mediaBox.getHeight();
                if (pageWidth <= 0 || pageHeight <= 0) {
                    continue;
                }
                List<LineBox> rawFragments = extractPageFragments(document, pageNo);
                List<LineBox> mergedLines = mergeSameVisualLines(rawFragments);
                List<ExtractedBox> pageBoxes = groupIntoBlocks(pageNo, mergedLines, pageWidth, pageHeight);
                allBoxes.addAll(pageBoxes);
            }
            return new ExtractionResult(pageCount, allBoxes);
        }
    }

    private List<LineBox> extractPageFragments(PDDocument document, int pageNo) throws IOException {
        List<LineBox> fragments = new ArrayList<>();
        PDFTextStripper stripper = new PDFTextStripper() {
            @Override
            protected void writeString(String text, List<TextPosition> textPositions) throws IOException {
                if (text == null || text.isBlank() || textPositions == null || textPositions.isEmpty()) {
                    return;
                }
                double minX = Double.POSITIVE_INFINITY;
                double minY = Double.POSITIVE_INFINITY;
                double maxX = Double.NEGATIVE_INFINITY;
                double maxY = Double.NEGATIVE_INFINITY;
                double fontSizeSum = 0;
                int visibleCount = 0;

                for (TextPosition tp : textPositions) {
                    String unicode = tp.getUnicode();
                    if (unicode == null || unicode.isBlank()) {
                        continue;
                    }
                    double x0 = tp.getXDirAdj();
                    double x1 = x0 + Math.max(tp.getWidthDirAdj(), 0.5);
                    double fontSize = tp.getFontSizeInPt() > 0 ? tp.getFontSizeInPt() : tp.getHeightDir();
                    double glyphHeight = Math.max(tp.getHeightDir(), fontSize * 0.85);
                    // PDFBox yDirAdj 为自页顶向下的基线位置，向上扣字高、向下留 25% 下伸部得到完整字框
                    double y0 = tp.getYDirAdj() - glyphHeight;
                    double y1 = tp.getYDirAdj() + glyphHeight * 0.25;
                    minX = Math.min(minX, x0);
                    minY = Math.min(minY, y0);
                    maxX = Math.max(maxX, x1);
                    maxY = Math.max(maxY, y1);
                    fontSizeSum += fontSize;
                    visibleCount++;
                }
                if (visibleCount > 0 && maxX > minX && maxY > minY) {
                    fragments.add(new LineBox(
                            text.strip(),
                            minX,
                            minY,
                            maxX,
                            maxY,
                            fontSizeSum / visibleCount
                    ));
                }
            }
        };
        stripper.setSortByPosition(true);
        stripper.setStartPage(pageNo);
        stripper.setEndPage(pageNo);
        stripper.getText(document);
        return fragments;
    }

    private List<LineBox> mergeSameVisualLines(List<LineBox> fragments) {
        if (fragments.isEmpty()) {
            return List.of();
        }
        List<LineBox> sorted = new ArrayList<>(fragments);
        sorted.sort(Comparator.comparingDouble(LineBox::y0).thenComparingDouble(LineBox::x0));

        List<LineBox> lines = new ArrayList<>();
        LineBox current = sorted.getFirst();
        for (int i = 1; i < sorted.size(); i++) {
            LineBox next = sorted.get(i);
            double refHeight = Math.max(current.height(), next.height());
            boolean sameRow = Math.abs(next.yCenter() - current.yCenter()) <= refHeight * 0.45;
            if (sameRow) {
                double horizontalGap = next.x0() - current.x1();
                String glue = horizontalGap > Math.max(2.0, current.fontSize() * 0.25) ? " " : "";
                current = new LineBox(
                        current.text() + glue + next.text(),
                        Math.min(current.x0(), next.x0()),
                        Math.min(current.y0(), next.y0()),
                        Math.max(current.x1(), next.x1()),
                        Math.max(current.y1(), next.y1()),
                        (current.fontSize() + next.fontSize()) / 2.0
                );
            } else {
                lines.add(current);
                current = next;
            }
        }
        lines.add(current);
        return lines;
    }

    private List<ExtractedBox> groupIntoBlocks(
            int pageNo,
            List<LineBox> lines,
            double pageWidth,
            double pageHeight) {
        if (lines.isEmpty()) {
            return List.of();
        }
        double medianFontSize = computeMedianFontSize(lines);
        List<ExtractedBox> blocks = new ArrayList<>();
        int boxIndex = 0;

        List<LineBox> buffer = new ArrayList<>();
        String bufferType = null;
        int bufferChars = 0;

        for (LineBox line : lines) {
            boolean heading = isHeadingLine(line, medianFontSize);
            String lineType = heading ? "HEADING" : "PARAGRAPH";
            if (buffer.isEmpty()) {
                buffer.add(line);
                bufferType = lineType;
                bufferChars = line.text().length();
                continue;
            }
            LineBox prev = buffer.getLast();
            double verticalGap = line.y0() - prev.y1();
            double maxMergeGap = Math.max(prev.height(), line.height()) * 1.45;
            boolean shouldSplit = heading
                    || "HEADING".equals(bufferType)
                    || verticalGap > maxMergeGap
                    || verticalGap < -Math.max(prev.height(), line.height()) * 0.5
                    || bufferChars + line.text().length() > MAX_PARAGRAPH_CHARS;

            if (shouldSplit) {
                blocks.add(toExtractedBox(pageNo, boxIndex++, bufferType, buffer, pageWidth, pageHeight));
                buffer = new ArrayList<>();
                buffer.add(line);
                bufferType = lineType;
                bufferChars = line.text().length();
            } else {
                buffer.add(line);
                bufferChars += line.text().length();
            }
        }
        if (!buffer.isEmpty()) {
            blocks.add(toExtractedBox(pageNo, boxIndex, bufferType, buffer, pageWidth, pageHeight));
        }
        return blocks;
    }

    private ExtractedBox toExtractedBox(
            int pageNo,
            int boxIndex,
            String blockType,
            List<LineBox> lines,
            double pageWidth,
            double pageHeight) {
        double minX = Double.POSITIVE_INFINITY;
        double minY = Double.POSITIVE_INFINITY;
        double maxX = Double.NEGATIVE_INFINITY;
        double maxY = Double.NEGATIVE_INFINITY;
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < lines.size(); i++) {
            LineBox line = lines.get(i);
            minX = Math.min(minX, line.x0());
            minY = Math.min(minY, line.y0());
            maxX = Math.max(maxX, line.x1());
            maxY = Math.max(maxY, line.y1());
            if (i > 0) {
                sb.append('\n');
            }
            sb.append(line.text());
        }
        double x0 = clamp(minX - BOX_PADDING_PT, 0, pageWidth);
        double y0 = clamp(minY - BOX_PADDING_PT, 0, pageHeight);
        double x1 = clamp(maxX + BOX_PADDING_PT, x0, pageWidth);
        double y1 = clamp(maxY + BOX_PADDING_PT, y0, pageHeight);

        double normX = round4(clamp(x0 / pageWidth, 0, 1));
        double normY = round4(clamp(y0 / pageHeight, 0, 1));
        double normW = round4(clamp((x1 - x0) / pageWidth, 0, 1 - normX));
        double normH = round4(clamp((y1 - y0) / pageHeight, 0, 1 - normY));

        return new ExtractedBox(
                pageNo,
                boxIndex,
                blockType,
                sb.toString(),
                round2(x0),
                round2(y0),
                round2(x1),
                round2(y1),
                round2(pageWidth),
                round2(pageHeight),
                normX,
                normY,
                normW,
                normH
        );
    }

    private double computeMedianFontSize(List<LineBox> lines) {
        List<Double> sizes = lines.stream().map(LineBox::fontSize).sorted().toList();
        return sizes.get(sizes.size() / 2);
    }

    private boolean isHeadingLine(LineBox line, double medianFontSize) {
        if (line.text().length() <= 64 && line.fontSize() >= medianFontSize * 1.18) {
            return true;
        }
        return line.text().length() <= 48 && HEADING_PREFIX.matcher(line.text()).matches();
    }

    private static double clamp(double value, double min, double max) {
        return Math.max(min, Math.min(max, value));
    }

    private static double round2(double value) {
        return Math.round(value * 100.0) / 100.0;
    }

    private static double round4(double value) {
        return Math.round(value * 10_000.0) / 10_000.0;
    }

    private record LineBox(String text, double x0, double y0, double x1, double y1, double fontSize) {
        double height() {
            return Math.max(y1 - y0, 1.0);
        }

        double yCenter() {
            return (y0 + y1) / 2.0;
        }
    }

    public record ExtractionResult(int pageCount, List<ExtractedBox> boxes) {
    }

    public record ExtractedBox(
            int pageNo,
            int boxIndex,
            String blockType,
            String textContent,
            double x0,
            double y0,
            double x1,
            double y1,
            double pageWidth,
            double pageHeight,
            double normX,
            double normY,
            double normW,
            double normH) {
    }
}
