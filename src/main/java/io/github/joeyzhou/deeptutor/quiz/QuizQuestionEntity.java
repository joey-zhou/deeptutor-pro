package io.github.joeyzhou.deeptutor.quiz;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

@TableName("dt_quiz_question")
public class QuizQuestionEntity {

    @TableId(type = IdType.AUTO)
    private Long id;
    private Long quizId;
    private Integer seq;
    private String topicName;
    private String prompt;
    private String optionsJson;
    private String questionType;
    private Integer correctIndex;
    private String correctIndicesJson;
    private Boolean allowPartialCredit;
    private String hintText;
    private String explanation;
    private Long sourceBoxId;
    private Integer sourcePage;
    private Double normX;
    private Double normY;
    private Double normW;
    private Double normH;
    private String sourceExcerpt;

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public Long getQuizId() {
        return quizId;
    }

    public void setQuizId(Long quizId) {
        this.quizId = quizId;
    }

    public Integer getSeq() {
        return seq;
    }

    public void setSeq(Integer seq) {
        this.seq = seq;
    }

    public String getTopicName() {
        return topicName;
    }

    public void setTopicName(String topicName) {
        this.topicName = topicName;
    }

    public String getPrompt() {
        return prompt;
    }

    public void setPrompt(String prompt) {
        this.prompt = prompt;
    }

    public String getOptionsJson() {
        return optionsJson;
    }

    public void setOptionsJson(String optionsJson) {
        this.optionsJson = optionsJson;
    }

    public String getQuestionType() {
        return questionType;
    }

    public void setQuestionType(String questionType) {
        this.questionType = questionType;
    }

    public Integer getCorrectIndex() {
        return correctIndex;
    }

    public void setCorrectIndex(Integer correctIndex) {
        this.correctIndex = correctIndex;
    }

    public String getCorrectIndicesJson() {
        return correctIndicesJson;
    }

    public void setCorrectIndicesJson(String correctIndicesJson) {
        this.correctIndicesJson = correctIndicesJson;
    }

    public Boolean getAllowPartialCredit() {
        return allowPartialCredit;
    }

    public void setAllowPartialCredit(Boolean allowPartialCredit) {
        this.allowPartialCredit = allowPartialCredit;
    }

    public String getHintText() {
        return hintText;
    }

    public void setHintText(String hintText) {
        this.hintText = hintText;
    }

    public String getExplanation() {
        return explanation;
    }

    public void setExplanation(String explanation) {
        this.explanation = explanation;
    }

    public Long getSourceBoxId() {
        return sourceBoxId;
    }

    public void setSourceBoxId(Long sourceBoxId) {
        this.sourceBoxId = sourceBoxId;
    }

    public Integer getSourcePage() {
        return sourcePage;
    }

    public void setSourcePage(Integer sourcePage) {
        this.sourcePage = sourcePage;
    }

    public Double getNormX() {
        return normX;
    }

    public void setNormX(Double normX) {
        this.normX = normX;
    }

    public Double getNormY() {
        return normY;
    }

    public void setNormY(Double normY) {
        this.normY = normY;
    }

    public Double getNormW() {
        return normW;
    }

    public void setNormW(Double normW) {
        this.normW = normW;
    }

    public Double getNormH() {
        return normH;
    }

    public void setNormH(Double normH) {
        this.normH = normH;
    }

    public String getSourceExcerpt() {
        return sourceExcerpt;
    }

    public void setSourceExcerpt(String sourceExcerpt) {
        this.sourceExcerpt = sourceExcerpt;
    }
}
