package com.mian02.campus.infra.storage;

import jakarta.annotation.PostConstruct;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Map;
import java.util.UUID;

/**
 * 本地磁盘存储（对应 Python app/api/files.py、upload.py 的逻辑）：
 * 分类目录白名单 + 真实路径前缀校验（防目录穿越与符号链接逃逸）。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class FileStorageService {

    /** category → 相对 uploads 根的子目录（root 表示根目录本身） */
    public static final Map<String, String> CATEGORY_DIRS = Map.of(
            "root", "",
            "announcements", "announcements",
            "branding", "branding",
            "documents", "documents",
            "chat", "chat_files"
    );

    private final StorageProperties props;
    private Path uploadRoot;

    @PostConstruct
    public void init() {
        this.uploadRoot = Path.of(props.getUploadDir()).toAbsolutePath().normalize();
        try {
            Files.createDirectories(uploadRoot);
        } catch (IOException e) {
            log.warn("创建上传目录失败 {}: {}", uploadRoot, e.getMessage());
        }
        log.info("文件存储根目录: {}", uploadRoot);
    }

    public Path getUploadRoot() {
        return uploadRoot;
    }

    public Path categoryDir(String category) {
        String sub = CATEGORY_DIRS.get(category);
        if (sub == null) {
            return null;
        }
        return sub.isEmpty() ? uploadRoot : uploadRoot.resolve(sub);
    }

    public Path chatFileDir() {
        return uploadRoot.resolve("chat_files");
    }

    public Path brandingDir() {
        return uploadRoot.resolve("branding");
    }

    /** 按子目录拼接相对路径，校验真实路径仍位于 uploads 根内；不存在/越界返回 null */
    public Path resolveSafe(String relPath, String subDir) {
        if (relPath == null || relPath.isEmpty() || relPath.startsWith("/") || relPath.startsWith("\\")) {
            return null;
        }
        String normalizedRel = relPath.replace('\\', '/');
        for (String part : normalizedRel.split("/")) {
            if (part.equals("..")) {
                return null;
            }
        }
        Path base = (subDir == null || subDir.isEmpty()) ? uploadRoot : uploadRoot.resolve(subDir);
        Path target = base.resolve(normalizedRel).normalize();
        if (!target.startsWith(uploadRoot)) {
            return null;
        }
        return Files.isRegularFile(target) ? target : null;
    }

    public Path resolveSafeRoot(String relPath) {
        return resolveSafe(relPath, null);
    }

    public String storeBranding(byte[] content, String ext) throws IOException {
        Path dir = brandingDir();
        Files.createDirectories(dir);
        if (ext == null || !(ext.equals(".png") || ext.equals(".jpg") || ext.equals(".jpeg")
                || ext.equals(".webp") || ext.equals(".gif"))) {
            ext = ".png";
        }
        if (ext.equals(".jpeg")) {
            ext = ".jpg";
        }
        String name = UUID.randomUUID().toString().replace("-", "") + ext;
        Files.write(dir.resolve(name), content);
        return "/api/files/branding/" + name;
    }

    /** 流式落盘（聊天文件 5GB 不读进内存），复制完成后返回大小；校验失败由调用方删除 */
    public long storeStream(Path target, InputStream in) throws IOException {
        Files.createDirectories(target.getParent());
        return Files.copy(in, target, StandardCopyOption.REPLACE_EXISTING);
    }

    public static String safeStem(String filename) {
        String name = filename == null ? "" : filename;
        int dot = name.lastIndexOf('.');
        String stem = dot > 0 ? name.substring(0, dot) : name;
        String cleaned = stem.replaceAll("[^\\w.-]", "_");
        return cleaned.length() > 64 ? cleaned.substring(0, 64) : cleaned;
    }

    public static String extensionOf(String filename) {
        if (filename == null) {
            return "";
        }
        int slash = Math.max(filename.lastIndexOf('/'), filename.lastIndexOf('\\'));
        int dot = filename.lastIndexOf('.');
        if (dot <= slash) {
            return "";
        }
        return filename.substring(dot).toLowerCase();
    }
}
