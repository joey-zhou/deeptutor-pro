package io.github.joeyzhou.deeptutor.courseware;

import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class PdfBoxCoordinateExtractorTest {

    private final PdfBoxCoordinateExtractor extractor = new PdfBoxCoordinateExtractor();
    private final CoursewareCitationRetriever retriever = new CoursewareCitationRetriever();

    @Test
    void extractsMultiPageParagraphsAndAccurateNormalizedBoundingBoxes() throws IOException {
        byte[] pdfBytes = buildSampleTextbookPdf();

        PdfBoxCoordinateExtractor.ExtractionResult result = extractor.extract(pdfBytes);

        assertThat(result.pageCount()).isEqualTo(2);
        assertThat(result.boxes()).hasSizeGreaterThanOrEqualTo(4);

        List<PdfBoxCoordinateExtractor.ExtractedBox> page1 = result.boxes().stream()
                .filter(b -> b.pageNo() == 1)
                .toList();
        List<PdfBoxCoordinateExtractor.ExtractedBox> page2 = result.boxes().stream()
                .filter(b -> b.pageNo() == 2)
                .toList();

        assertThat(page1).isNotEmpty();
        assertThat(page2).isNotEmpty();
        assertThat(page1.getFirst().blockType()).isEqualTo("HEADING");
        assertThat(page1.getFirst().textContent()).contains("Chapter 1");

        // 验证顶部标题 normY 小于下方例题段落，且所有归一化坐标严格落在 [0, 1] 区间
        PdfBoxCoordinateExtractor.ExtractedBox heading = page1.getFirst();
        PdfBoxCoordinateExtractor.ExtractedBox example = page1.stream()
                .filter(b -> b.textContent().contains("discriminant"))
                .findFirst()
                .orElseThrow();
        assertThat(heading.normY()).isLessThan(example.normY());

        for (PdfBoxCoordinateExtractor.ExtractedBox box : result.boxes()) {
            assertThat(box.normX()).isBetween(0.0, 1.0);
            assertThat(box.normY()).isBetween(0.0, 1.0);
            assertThat(box.normW()).isGreaterThan(0.0).isLessThanOrEqualTo(1.0);
            assertThat(box.normH()).isGreaterThan(0.0).isLessThanOrEqualTo(1.0);
            assertThat(box.normX() + box.normW()).isLessThanOrEqualTo(1.0001);
            assertThat(box.normY() + box.normH()).isLessThanOrEqualTo(1.0001);
            assertThat(box.x1()).isGreaterThan(box.x0());
            assertThat(box.y1()).isGreaterThan(box.y0());
        }

        // 验证检索器精准命中第 2 页抛物线顶点公式段落并返回对应页码与非零 BBox
        List<CoursewarePageBoxEntity> entities = result.boxes().stream().map(this::toEntity).toList();
        List<CoursewareCitationRetriever.ScoredBox> hits = retriever.retrieveTopK(
                "How do I find vertex axis of symmetry for parabola?", entities, 2);
        assertThat(hits).isNotEmpty();
        assertThat(hits.getFirst().box().getPageNo()).isEqualTo(2);
        assertThat(hits.getFirst().box().getTextContent()).contains("axis of symmetry");
        assertThat(hits.getFirst().box().getNormY()).isBetween(0.15, 0.55);
    }

    private CoursewarePageBoxEntity toEntity(PdfBoxCoordinateExtractor.ExtractedBox box) {
        CoursewarePageBoxEntity entity = new CoursewarePageBoxEntity();
        entity.setId((long) (box.pageNo() * 100 + box.boxIndex()));
        entity.setPageNo(box.pageNo());
        entity.setBoxIndex(box.boxIndex());
        entity.setBlockType(box.blockType());
        entity.setTextContent(box.textContent());
        entity.setX0(box.x0());
        entity.setY0(box.y0());
        entity.setX1(box.x1());
        entity.setY1(box.y1());
        entity.setPageWidth(box.pageWidth());
        entity.setPageHeight(box.pageHeight());
        entity.setNormX(box.normX());
        entity.setNormY(box.normY());
        entity.setNormW(box.normW());
        entity.setNormH(box.normH());
        return entity;
    }

    private byte[] buildSampleTextbookPdf() throws IOException {
        try (PDDocument doc = new PDDocument(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            PDType1Font bold = new PDType1Font(Standard14Fonts.FontName.HELVETICA_BOLD);
            PDType1Font regular = new PDType1Font(Standard14Fonts.FontName.HELVETICA);

            PDPage p1 = new PDPage(PDRectangle.A4);
            doc.addPage(p1);
            try (PDPageContentStream cs = new PDPageContentStream(doc, p1)) {
                writeLine(cs, bold, 18, 60, 760, "Chapter 1 Quadratic Functions");
                writeLine(cs, regular, 11, 60, 700, "A quadratic equation has the standard form ax^2 + bx + c = 0.");
                writeLine(cs, regular, 11, 60, 684, "The discriminant delta = b^2 - 4ac determines the number of real roots.");
                writeLine(cs, regular, 11, 60, 560, "Example 1: Solve x^2 - 5x + 6 = 0 by factoring into two linear terms.");
            }

            PDPage p2 = new PDPage(PDRectangle.A4);
            doc.addPage(p2);
            try (PDPageContentStream cs = new PDPageContentStream(doc, p2)) {
                writeLine(cs, bold, 18, 60, 760, "Chapter 2 Parabola Vertex Form");
                writeLine(cs, regular, 11, 60, 640, "For y = a(x - h)^2 + k, the parabola vertex is located at (h, k).");
                writeLine(cs, regular, 11, 60, 624, "The vertical axis of symmetry passes through x = -b / (2a).");
            }

            doc.save(out);
            return out.toByteArray();
        }
    }

    private void writeLine(PDPageContentStream cs, PDType1Font font, float size, float x, float y, String text)
            throws IOException {
        cs.beginText();
        cs.setFont(font, size);
        cs.newLineAtOffset(x, y);
        cs.showText(text);
        cs.endText();
    }
}
