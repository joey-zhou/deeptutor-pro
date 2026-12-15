package io.github.joeyzhou.deeptutor.engine;

import io.github.joeyzhou.deeptutor.courseware.CoursewarePageBoxEntity;

public record TutorCitation(
        Long coursewareId,
        String coursewareTitle,
        int pageNo,
        Long boxId,
        int boxIndex,
        String blockType,
        String excerpt,
        double normX,
        double normY,
        double normW,
        double normH,
        double score) {

    public static TutorCitation fromBox(CoursewarePageBoxEntity box, String title, double score) {
        String text = box.getTextContent() == null ? "" : box.getTextContent().strip();
        String excerpt = text.length() > 180 ? text.substring(0, 180) + "..." : text;
        return new TutorCitation(
                box.getCoursewareId(),
                title,
                box.getPageNo(),
                box.getId(),
                box.getBoxIndex(),
                box.getBlockType(),
                excerpt,
                box.getNormX(),
                box.getNormY(),
                box.getNormW(),
                box.getNormH(),
                score
        );
    }
}
