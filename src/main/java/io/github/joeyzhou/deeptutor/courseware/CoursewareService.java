package io.github.joeyzhou.deeptutor.courseware;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import io.github.joeyzhou.deeptutor.academic.AcademicAccessGuard;
import io.github.joeyzhou.deeptutor.academic.AuthUser;
import io.github.joeyzhou.deeptutor.academic.ClassMemberEntity;
import io.github.joeyzhou.deeptutor.academic.ClassMemberMapper;
import io.github.joeyzhou.deeptutor.academic.RoleType;
import io.github.joeyzhou.deeptutor.common.BizException;
import io.github.joeyzhou.deeptutor.quiz.QuizAttemptEntity;
import io.github.joeyzhou.deeptutor.quiz.QuizAttemptMapper;
import io.github.joeyzhou.deeptutor.quiz.QuizEntity;
import io.github.joeyzhou.deeptutor.quiz.QuizMapper;
import io.github.joeyzhou.deeptutor.quiz.QuizQuestionEntity;
import io.github.joeyzhou.deeptutor.quiz.QuizQuestionMapper;
import io.github.joeyzhou.deeptutor.quiz.ReviewCardEntity;
import io.github.joeyzhou.deeptutor.quiz.ReviewCardMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

@Service
public class CoursewareService {

    private final CoursewareMapper coursewareMapper;
    private final CoursewarePageBoxMapper pageBoxMapper;
    private final CoursewareChunkIndexMapper chunkIndexMapper;
    private final ClassroomCoursewareMapper classroomCoursewareMapper;
    private final ClassMemberMapper classMemberMapper;
    private final QuizMapper quizMapper;
    private final QuizQuestionMapper quizQuestionMapper;
    private final QuizAttemptMapper quizAttemptMapper;
    private final ReviewCardMapper reviewCardMapper;
    private final AcademicAccessGuard accessGuard;
    private final PdfBoxCoordinateExtractor extractor;
    private final CoursewareStorageService storageService;
    private final CoursewareCitationRetriever retriever;

    public CoursewareService(
            CoursewareMapper coursewareMapper,
            CoursewarePageBoxMapper pageBoxMapper,
            CoursewareChunkIndexMapper chunkIndexMapper,
            ClassroomCoursewareMapper classroomCoursewareMapper,
            ClassMemberMapper classMemberMapper,
            QuizMapper quizMapper,
            QuizQuestionMapper quizQuestionMapper,
            QuizAttemptMapper quizAttemptMapper,
            ReviewCardMapper reviewCardMapper,
            AcademicAccessGuard accessGuard,
            PdfBoxCoordinateExtractor extractor,
            CoursewareStorageService storageService,
            CoursewareCitationRetriever retriever) {
        this.coursewareMapper = coursewareMapper;
        this.pageBoxMapper = pageBoxMapper;
        this.chunkIndexMapper = chunkIndexMapper;
        this.classroomCoursewareMapper = classroomCoursewareMapper;
        this.classMemberMapper = classMemberMapper;
        this.quizMapper = quizMapper;
        this.quizQuestionMapper = quizQuestionMapper;
        this.quizAttemptMapper = quizAttemptMapper;
        this.reviewCardMapper = reviewCardMapper;
        this.accessGuard = accessGuard;
        this.extractor = extractor;
        this.storageService = storageService;
        this.retriever = retriever;
    }

    @Transactional
    public CoursewareView uploadPdf(AuthUser actor, String title, String fileName, byte[] pdfBytes, Long classroomId) {
        accessGuard.requireInstructorOrAdmin(actor);
        if (pdfBytes == null || pdfBytes.length < 5 || !hasPdfMagic(pdfBytes)) {
            throw BizException.badRequest("INVALID_PDF", "请上传有效的 PDF 教材文件");
        }
        PdfBoxCoordinateExtractor.ExtractionResult extracted;
        try {
            extracted = extractor.extract(pdfBytes);
        } catch (IOException ex) {
            throw BizException.badRequest("PDF_PARSE_FAILED", "PDF 解析失败，请确认文件未加密或损坏");
        }

        String safeFileName = (fileName == null || fileName.isBlank()) ? "courseware.pdf" : fileName.trim();
        String safeTitle = (title == null || title.isBlank())
                ? safeFileName.replaceFirst("(?i)\\.pdf$", "")
                : title.trim();

        CoursewareEntity entity = new CoursewareEntity();
        entity.setInstitutionId(actor.institutionId());
        entity.setUploaderId(actor.userId());
        entity.setTitle(safeTitle);
        entity.setFileName(safeFileName);
        entity.setStoragePath("pending");
        entity.setSha256(storageService.sha256(pdfBytes));
        entity.setPageCount(extracted.pageCount());
        entity.setBoxCount(extracted.boxes().size());
        entity.setStatus("READY");
        coursewareMapper.insert(entity);

        String relativePath = storageService.savePdf(actor.institutionId(), entity.getId(), pdfBytes);
        entity.setStoragePath(relativePath);
        coursewareMapper.updateById(entity);

        for (PdfBoxCoordinateExtractor.ExtractedBox box : extracted.boxes()) {
            CoursewarePageBoxEntity boxEntity = new CoursewarePageBoxEntity();
            boxEntity.setInstitutionId(actor.institutionId());
            boxEntity.setCoursewareId(entity.getId());
            boxEntity.setPageNo(box.pageNo());
            boxEntity.setBoxIndex(box.boxIndex());
            boxEntity.setBlockType(box.blockType());
            boxEntity.setTextContent(box.textContent());
            boxEntity.setX0(box.x0());
            boxEntity.setY0(box.y0());
            boxEntity.setX1(box.x1());
            boxEntity.setY1(box.y1());
            boxEntity.setPageWidth(box.pageWidth());
            boxEntity.setPageHeight(box.pageHeight());
            boxEntity.setNormX(box.normX());
            boxEntity.setNormY(box.normY());
            boxEntity.setNormW(box.normW());
            boxEntity.setNormH(box.normH());
            pageBoxMapper.insert(boxEntity);

            // 同步写入单文档分片向量索引记录，便于删除时按文档精准增量清理
            LocalChunkIndexer.ChunkIndexData indexData = LocalChunkIndexer.build(box.textContent());
            CoursewareChunkIndexEntity idx = new CoursewareChunkIndexEntity();
            idx.setInstitutionId(actor.institutionId());
            idx.setCoursewareId(entity.getId());
            idx.setPageBoxId(boxEntity.getId());
            idx.setPageNo(box.pageNo());
            idx.setTokenFingerprint(indexData.tokenFingerprint());
            idx.setEmbeddingJson(indexData.embeddingJson());
            idx.setEmbeddingModel(indexData.embeddingModel());
            idx.setVectorDim(indexData.vectorDim());
            chunkIndexMapper.insert(idx);
        }

        if (classroomId != null) {
            publishToClassroom(actor, entity.getId(), classroomId);
        }
        return toView(entity, findPublishedClassroomIds(actor.institutionId(), entity.getId()));
    }

    @Transactional
    public ClassroomCoursewareEntity publishToClassroom(AuthUser actor, Long coursewareId, Long classroomId) {
        accessGuard.requireClassroomManageAccess(actor, classroomId);
        CoursewareEntity courseware = requireCoursewareInInstitution(actor, coursewareId);
        ClassroomCoursewareEntity existing = classroomCoursewareMapper.selectOne(
                new LambdaQueryWrapper<ClassroomCoursewareEntity>()
                        .eq(ClassroomCoursewareEntity::getInstitutionId, actor.institutionId())
                        .eq(ClassroomCoursewareEntity::getClassroomId, classroomId)
                        .eq(ClassroomCoursewareEntity::getCoursewareId, courseware.getId()));
        if (existing != null) {
            return existing;
        }
        ClassroomCoursewareEntity pub = new ClassroomCoursewareEntity();
        pub.setInstitutionId(actor.institutionId());
        pub.setClassroomId(classroomId);
        pub.setCoursewareId(courseware.getId());
        pub.setPublishedBy(actor.userId());
        classroomCoursewareMapper.insert(pub);
        return pub;
    }

    /**
     * 单文档精准增量清理：仅移除该教材关联的分片向量索引、页面 BBox、下发关系、关联测验与 PDF 文件，
     * 绝不影响同机构其他教材索引，无需触发全库重建。
     */
    @Transactional
    public CoursewareDeleteResult deleteCourseware(AuthUser actor, Long coursewareId) {
        accessGuard.requireInstructorOrAdmin(actor);
        CoursewareEntity courseware = requireCoursewareInInstitution(actor, coursewareId);

        int deletedIndexRecords = chunkIndexMapper.delete(new LambdaQueryWrapper<CoursewareChunkIndexEntity>()
                .eq(CoursewareChunkIndexEntity::getInstitutionId, actor.institutionId())
                .eq(CoursewareChunkIndexEntity::getCoursewareId, coursewareId));

        int deletedBoxes = pageBoxMapper.delete(new LambdaQueryWrapper<CoursewarePageBoxEntity>()
                .eq(CoursewarePageBoxEntity::getInstitutionId, actor.institutionId())
                .eq(CoursewarePageBoxEntity::getCoursewareId, coursewareId));

        int detachedClassrooms = classroomCoursewareMapper.delete(
                new LambdaQueryWrapper<ClassroomCoursewareEntity>()
                        .eq(ClassroomCoursewareEntity::getInstitutionId, actor.institutionId())
                        .eq(ClassroomCoursewareEntity::getCoursewareId, coursewareId));

        int deletedQuizzes = deleteQuizzesByCourseware(actor.institutionId(), coursewareId);

        coursewareMapper.deleteById(coursewareId);
        boolean deletedFile = storageService.deletePdf(courseware.getStoragePath());

        Long remainingChunks = chunkIndexMapper.selectCount(new LambdaQueryWrapper<CoursewareChunkIndexEntity>()
                .eq(CoursewareChunkIndexEntity::getInstitutionId, actor.institutionId()));

        return new CoursewareDeleteResult(
                coursewareId,
                courseware.getTitle(),
                deletedIndexRecords,
                deletedBoxes,
                detachedClassrooms,
                deletedQuizzes,
                deletedFile,
                remainingChunks == null ? 0 : remainingChunks.intValue(),
                false
        );
    }

    public IndexStatsView getIndexStats(AuthUser actor) {
        accessGuard.requireInstructorOrAdmin(actor);
        List<CoursewareEntity> coursewares = coursewareMapper.selectList(new LambdaQueryWrapper<CoursewareEntity>()
                .eq(CoursewareEntity::getInstitutionId, actor.institutionId())
                .orderByDesc(CoursewareEntity::getId));
        List<CoursewareChunkIndexEntity> chunks = chunkIndexMapper.selectList(
                new LambdaQueryWrapper<CoursewareChunkIndexEntity>()
                        .eq(CoursewareChunkIndexEntity::getInstitutionId, actor.institutionId()));
        Map<Long, Integer> chunkCounts = new HashMap<>();
        for (CoursewareChunkIndexEntity chunk : chunks) {
            chunkCounts.merge(chunk.getCoursewareId(), 1, Integer::sum);
        }
        List<DocumentIndexStat> docs = coursewares.stream()
                .map(cw -> new DocumentIndexStat(cw.getId(), cw.getTitle(), chunkCounts.getOrDefault(cw.getId(), 0)))
                .toList();
        return new IndexStatsView(coursewares.size(), chunks.size(), LocalChunkIndexer.MODEL_NAME, docs);
    }

    private int deleteQuizzesByCourseware(Long institutionId, Long coursewareId) {
        List<QuizEntity> quizzes = quizMapper.selectList(new LambdaQueryWrapper<QuizEntity>()
                .eq(QuizEntity::getInstitutionId, institutionId)
                .eq(QuizEntity::getCoursewareId, coursewareId));
        if (quizzes.isEmpty()) {
            return 0;
        }
        List<Long> quizIds = quizzes.stream().map(QuizEntity::getId).toList();
        List<QuizQuestionEntity> questions = quizQuestionMapper.selectList(
                new LambdaQueryWrapper<QuizQuestionEntity>().in(QuizQuestionEntity::getQuizId, quizIds));
        if (!questions.isEmpty()) {
            List<Long> qIds = questions.stream().map(QuizQuestionEntity::getId).toList();
            reviewCardMapper.delete(new LambdaQueryWrapper<ReviewCardEntity>()
                    .eq(ReviewCardEntity::getInstitutionId, institutionId)
                    .in(ReviewCardEntity::getQuestionId, qIds));
            quizQuestionMapper.delete(new LambdaQueryWrapper<QuizQuestionEntity>()
                    .in(QuizQuestionEntity::getQuizId, quizIds));
        }
        quizAttemptMapper.delete(new LambdaQueryWrapper<QuizAttemptEntity>()
                .eq(QuizAttemptEntity::getInstitutionId, institutionId)
                .in(QuizAttemptEntity::getQuizId, quizIds));
        return quizMapper.delete(new LambdaQueryWrapper<QuizEntity>()
                .eq(QuizEntity::getInstitutionId, institutionId)
                .eq(QuizEntity::getCoursewareId, coursewareId));
    }

    public List<CoursewareView> listInstitutionCourseware(AuthUser actor) {
        accessGuard.requireInstructorOrAdmin(actor);
        List<CoursewareEntity> list = coursewareMapper.selectList(new LambdaQueryWrapper<CoursewareEntity>()
                .eq(CoursewareEntity::getInstitutionId, actor.institutionId())
                .orderByDesc(CoursewareEntity::getId));
        return list.stream()
                .map(cw -> toView(cw, findPublishedClassroomIds(actor.institutionId(), cw.getId())))
                .toList();
    }

    public List<CoursewareView> listClassroomCourseware(AuthUser actor, Long classroomId) {
        accessGuard.requireClassroomAccess(actor, classroomId);
        List<ClassroomCoursewareEntity> pubs = classroomCoursewareMapper.selectList(
                new LambdaQueryWrapper<ClassroomCoursewareEntity>()
                        .eq(ClassroomCoursewareEntity::getInstitutionId, actor.institutionId())
                        .eq(ClassroomCoursewareEntity::getClassroomId, classroomId)
                        .orderByDesc(ClassroomCoursewareEntity::getId));
        if (pubs.isEmpty()) {
            return List.of();
        }
        List<Long> cwIds = pubs.stream().map(ClassroomCoursewareEntity::getCoursewareId).distinct().toList();
        Map<Long, CoursewareEntity> map = coursewareMapper.selectByIds(cwIds).stream()
                .collect(Collectors.toMap(CoursewareEntity::getId, Function.identity()));
        return cwIds.stream()
                .map(map::get)
                .filter(cw -> cw != null && cw.getInstitutionId().equals(actor.institutionId()))
                .map(cw -> toView(cw, List.of(classroomId)))
                .toList();
    }

    public CoursewareEntity requireCoursewareReadAccess(AuthUser actor, Long coursewareId, Long classroomId) {
        CoursewareEntity courseware = requireCoursewareInInstitution(actor, coursewareId);
        if (actor.isInstructorOrAdmin()) {
            return courseware;
        }
        if (classroomId != null) {
            accessGuard.requireClassroomAccess(actor, classroomId);
            Long published = classroomCoursewareMapper.selectCount(new LambdaQueryWrapper<ClassroomCoursewareEntity>()
                    .eq(ClassroomCoursewareEntity::getInstitutionId, actor.institutionId())
                    .eq(ClassroomCoursewareEntity::getClassroomId, classroomId)
                    .eq(ClassroomCoursewareEntity::getCoursewareId, coursewareId));
            if (published != null && published > 0) {
                return courseware;
            }
            throw BizException.forbidden("COURSEWARE_NOT_PUBLISHED", "该教材尚未下发到当前班级");
        }
        List<Long> accessibleClassIds = findAccessibleClassroomIds(actor);
        if (!accessibleClassIds.isEmpty()) {
            Long published = classroomCoursewareMapper.selectCount(new LambdaQueryWrapper<ClassroomCoursewareEntity>()
                    .eq(ClassroomCoursewareEntity::getInstitutionId, actor.institutionId())
                    .in(ClassroomCoursewareEntity::getClassroomId, accessibleClassIds)
                    .eq(ClassroomCoursewareEntity::getCoursewareId, coursewareId));
            if (published != null && published > 0) {
                return courseware;
            }
        }
        throw BizException.forbidden("COURSEWARE_ACCESS_DENIED", "无权访问未下发到本人班级的教材");
    }

    public List<CoursewarePageBoxEntity> listPageBoxes(
            AuthUser actor,
            Long coursewareId,
            Long classroomId,
            Integer pageNo) {
        requireCoursewareReadAccess(actor, coursewareId, classroomId);
        LambdaQueryWrapper<CoursewarePageBoxEntity> wrapper = new LambdaQueryWrapper<CoursewarePageBoxEntity>()
                .eq(CoursewarePageBoxEntity::getInstitutionId, actor.institutionId())
                .eq(CoursewarePageBoxEntity::getCoursewareId, coursewareId)
                .orderByAsc(CoursewarePageBoxEntity::getPageNo)
                .orderByAsc(CoursewarePageBoxEntity::getBoxIndex);
        if (pageNo != null) {
            wrapper.eq(CoursewarePageBoxEntity::getPageNo, pageNo);
        }
        return pageBoxMapper.selectList(wrapper);
    }

    public List<CoursewareCitationRetriever.ScoredBox> searchBoxes(
            AuthUser actor,
            Long coursewareId,
            Long classroomId,
            String query,
            int topK) {
        List<CoursewarePageBoxEntity> allBoxes = listPageBoxes(actor, coursewareId, classroomId, null);
        return retriever.retrieveTopK(query, allBoxes, topK);
    }

    public PdfDownload loadPdfBytes(AuthUser actor, Long coursewareId, Long classroomId) {
        CoursewareEntity courseware = requireCoursewareReadAccess(actor, coursewareId, classroomId);
        byte[] content = storageService.loadPdf(courseware.getStoragePath());
        return new PdfDownload(courseware.getFileName(), content);
    }

    private CoursewareEntity requireCoursewareInInstitution(AuthUser actor, Long coursewareId) {
        CoursewareEntity entity = coursewareMapper.selectById(coursewareId);
        if (entity == null) {
            throw BizException.notFound("COURSEWARE_NOT_FOUND", "教材不存在");
        }
        accessGuard.requireInstitutionMatch(actor, entity.getInstitutionId());
        return entity;
    }

    private List<Long> findPublishedClassroomIds(Long institutionId, Long coursewareId) {
        return classroomCoursewareMapper.selectList(new LambdaQueryWrapper<ClassroomCoursewareEntity>()
                        .eq(ClassroomCoursewareEntity::getInstitutionId, institutionId)
                        .eq(ClassroomCoursewareEntity::getCoursewareId, coursewareId))
                .stream()
                .map(ClassroomCoursewareEntity::getClassroomId)
                .toList();
    }

    private List<Long> findAccessibleClassroomIds(AuthUser actor) {
        if (actor.role() == RoleType.STUDENT) {
            return classMemberMapper.selectList(new LambdaQueryWrapper<ClassMemberEntity>()
                            .eq(ClassMemberEntity::getInstitutionId, actor.institutionId())
                            .eq(ClassMemberEntity::getUserId, actor.userId()))
                    .stream()
                    .map(ClassMemberEntity::getClassroomId)
                    .toList();
        }
        if (actor.role() == RoleType.GUARDIAN) {
            List<Long> boundIds = accessGuard.findBoundStudentIds(actor.institutionId(), actor.userId());
            if (boundIds.isEmpty()) {
                return Collections.emptyList();
            }
            return classMemberMapper.selectList(new LambdaQueryWrapper<ClassMemberEntity>()
                            .eq(ClassMemberEntity::getInstitutionId, actor.institutionId())
                            .in(ClassMemberEntity::getUserId, boundIds))
                    .stream()
                    .map(ClassMemberEntity::getClassroomId)
                    .distinct()
                    .toList();
        }
        return Collections.emptyList();
    }

    private static boolean hasPdfMagic(byte[] bytes) {
        return "%PDF-".equals(new String(bytes, 0, 5, StandardCharsets.US_ASCII));
    }

    private CoursewareView toView(CoursewareEntity entity, List<Long> publishedClassroomIds) {
        return new CoursewareView(
                entity.getId(),
                entity.getInstitutionId(),
                entity.getTitle(),
                entity.getFileName(),
                entity.getPageCount(),
                entity.getBoxCount(),
                entity.getStatus(),
                publishedClassroomIds,
                entity.getCreatedAt() == null ? "" : entity.getCreatedAt().toString()
        );
    }

    public record CoursewareView(
            Long id,
            Long institutionId,
            String title,
            String fileName,
            Integer pageCount,
            Integer boxCount,
            String status,
            List<Long> publishedClassroomIds,
            String createdAt) {
    }

    public record PdfDownload(String fileName, byte[] content) {
    }

    public record CoursewareDeleteResult(
            Long coursewareId,
            String title,
            int deletedIndexRecords,
            int deletedBoxes,
            int detachedClassrooms,
            int deletedQuizzes,
            boolean deletedFile,
            int remainingInstitutionChunks,
            boolean rebuildRequired) {
    }

    public record DocumentIndexStat(Long coursewareId, String title, int indexedChunkCount) {
    }

    public record IndexStatsView(
            int coursewareCount,
            int totalIndexedChunks,
            String embeddingModel,
            List<DocumentIndexStat> documents) {
    }
}
