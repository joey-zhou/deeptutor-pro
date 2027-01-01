package io.github.joeyzhou.deeptutor.courseware;

import io.github.joeyzhou.deeptutor.common.BizException;
import io.github.joeyzhou.deeptutor.common.DeepTutorProperties;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

/**
 * 按机构隔离存储教材 PDF（./data/courseware/<institutionId>/<coursewareId>.pdf），并校验路径防穿越。
 */
@Service
public class CoursewareStorageService {

    private final Path baseDir;

    public CoursewareStorageService(DeepTutorProperties properties) {
        this.baseDir = Path.of(properties.getStorage().getCoursewareDir()).toAbsolutePath().normalize();
    }

    public String savePdf(Long institutionId, Long coursewareId, byte[] content) {
        try {
            Path instDir = baseDir.resolve(String.valueOf(institutionId)).normalize();
            if (!instDir.startsWith(baseDir)) {
                throw BizException.badRequest("INVALID_STORAGE_PATH", "非法存储路径");
            }
            Files.createDirectories(instDir);
            Path target = instDir.resolve(coursewareId + ".pdf").normalize();
            if (!target.startsWith(instDir)) {
                throw BizException.badRequest("INVALID_STORAGE_PATH", "非法文件路径");
            }
            Files.write(target, content);
            return institutionId + "/" + coursewareId + ".pdf";
        } catch (IOException ex) {
            throw new IllegalStateException("Failed to store courseware PDF", ex);
        }
    }

    public byte[] loadPdf(String relativePath) {
        try {
            Path resolved = baseDir.resolve(relativePath).normalize();
            if (!resolved.startsWith(baseDir) || !Files.exists(resolved)) {
                throw BizException.notFound("COURSEWARE_FILE_MISSING", "教材 PDF 文件不存在");
            }
            return Files.readAllBytes(resolved);
        } catch (IOException ex) {
            throw new IllegalStateException("Failed to read courseware PDF", ex);
        }
    }

    public boolean deletePdf(String relativePath) {
        if (relativePath == null || relativePath.isBlank() || "pending".equals(relativePath)) {
            return false;
        }
        try {
            Path resolved = baseDir.resolve(relativePath).normalize();
            if (!resolved.startsWith(baseDir)) {
                throw BizException.badRequest("INVALID_STORAGE_PATH", "非法文件路径");
            }
            return Files.deleteIfExists(resolved);
        } catch (IOException ex) {
            throw new IllegalStateException("Failed to delete courseware PDF", ex);
        }
    }

    public String sha256(byte[] content) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(md.digest(content));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 unavailable", ex);
        }
    }
}
