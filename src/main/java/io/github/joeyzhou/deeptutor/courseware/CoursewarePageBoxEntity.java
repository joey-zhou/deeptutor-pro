package io.github.joeyzhou.deeptutor.courseware;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

@TableName("dt_courseware_page_box")
public class CoursewarePageBoxEntity {

    @TableId(type = IdType.AUTO)
    private Long id;
    private Long institutionId;
    private Long coursewareId;
    private Integer pageNo;
    private Integer boxIndex;
    private String blockType;
    private String textContent;
    private Double x0;
    private Double y0;
    private Double x1;
    private Double y1;
    private Double pageWidth;
    private Double pageHeight;
    private Double normX;
    private Double normY;
    private Double normW;
    private Double normH;

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public Long getInstitutionId() {
        return institutionId;
    }

    public void setInstitutionId(Long institutionId) {
        this.institutionId = institutionId;
    }

    public Long getCoursewareId() {
        return coursewareId;
    }

    public void setCoursewareId(Long coursewareId) {
        this.coursewareId = coursewareId;
    }

    public Integer getPageNo() {
        return pageNo;
    }

    public void setPageNo(Integer pageNo) {
        this.pageNo = pageNo;
    }

    public Integer getBoxIndex() {
        return boxIndex;
    }

    public void setBoxIndex(Integer boxIndex) {
        this.boxIndex = boxIndex;
    }

    public String getBlockType() {
        return blockType;
    }

    public void setBlockType(String blockType) {
        this.blockType = blockType;
    }

    public String getTextContent() {
        return textContent;
    }

    public void setTextContent(String textContent) {
        this.textContent = textContent;
    }

    public Double getX0() {
        return x0;
    }

    public void setX0(Double x0) {
        this.x0 = x0;
    }

    public Double getY0() {
        return y0;
    }

    public void setY0(Double y0) {
        this.y0 = y0;
    }

    public Double getX1() {
        return x1;
    }

    public void setX1(Double x1) {
        this.x1 = x1;
    }

    public Double getY1() {
        return y1;
    }

    public void setY1(Double y1) {
        this.y1 = y1;
    }

    public Double getPageWidth() {
        return pageWidth;
    }

    public void setPageWidth(Double pageWidth) {
        this.pageWidth = pageWidth;
    }

    public Double getPageHeight() {
        return pageHeight;
    }

    public void setPageHeight(Double pageHeight) {
        this.pageHeight = pageHeight;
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
}
