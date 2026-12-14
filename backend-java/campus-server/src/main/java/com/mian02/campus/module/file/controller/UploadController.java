package com.mian02.campus.module.file.controller;

import com.mian02.campus.common.exception.BizException;
import com.mian02.campus.infra.redis.RateLimitService;
import com.mian02.campus.infra.security.AuthenticatedUser;
import com.mian02.campus.infra.storage.FileStorageService;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.tika.Tika;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.SecureRandom;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * 文件上传（1:1 复刻 Python app/api/upload.py）：
 * - /api/upload：multipart，50MB，扩展名白名单 + Tika 内容嗅探 + zip 炸弹/路径穿越校验 + 用户/IP 双维限流
 * - /api/upload/chat-file：裸 body 流式落盘，最大 5GB，保存到 chat_files
 */
@Slf4j
@RestController
@RequestMapping("/api/upload")
@RequiredArgsConstructor
public class UploadController {

    private static final long MAX_FILE_SIZE = 50L * 1024 * 1024;
    private static final long CHAT_FILE_MAX_SIZE = 5L * 1024 * 1024 * 1024;
    private static final int MAX_UPLOADS_PER_MINUTE = 20;

    private static final Set<String> ALLOWED_TYPES = Set.of(
            ".jpg", ".jpeg", ".png", ".gif", ".bmp", ".pdf", ".doc", ".docx", ".xls", ".xlsx",
            ".ppt", ".pptx", ".txt", ".zip", ".rar",
            ".webm", ".m4a", ".mp3", ".wav", ".ogg", ".opus", ".aac", ".amr");

    private static final String[] ALLOWED_MIME_PREFIXES = {
            "image/", "audio/", "video/webm",
            "application/pdf", "application/vnd.openxmlformats-officedocument",
            "application/msword", "application/vnd.ms-excel", "application/vnd.ms-powerpoint",
            "text/plain", "application/zip", "application/x-rar", "application/x-zip-compressed"
    };

    private static final Set<String> CHAT_ALLOWED_TYPES = Set.of(
            ".jpg", ".jpeg", ".png", ".gif", ".bmp", ".pdf", ".doc", ".docx", ".xls", ".xlsx",
            ".ppt", ".pptx", ".txt", ".zip", ".rar",
            ".webm", ".m4a", ".mp3", ".wav", ".ogg", ".opus", ".aac", ".amr",
            ".mp4", ".mov", ".avi", ".mkv", ".wmv", ".flv", ".m4v",
            ".7z", ".tar", ".gz", ".tgz", ".bz2", ".xz",
            ".csv", ".md", ".json", ".xml");

    private static final String[] CHAT_ALLOWED_MIME_PREFIXES = {
            "image/", "audio/", "video/webm",
            "application/pdf", "application/vnd.openxmlformats-officedocument",
            "application/msword", "application/vnd.ms-excel", "application/vnd.ms-powerpoint",
            "text/plain", "application/zip", "application/x-rar", "application/x-zip-compressed",
            "video/",
            "application/x-7z-compressed", "application/x-tar", "application/gzip",
            "application/x-gzip", "application/x-bzip2", "application/x-xz",
            "application/x-compressed-tar", "application/json", "application/xml"
    };

    private static final int ZIP_MAX_MEMBERS = 200;
    private static final long ZIP_MAX_MEMBER_SIZE = 50L * 1024 * 1024;
    private static final long ZIP_MAX_TOTAL_SIZE = 300L * 1024 * 1024;

    private static final SecureRandom RANDOM = new SecureRandom();
    private final Tika tika = new Tika();

    private final FileStorageService storage;
    private final RateLimitService rateLimitService;

    // ==================== /api/upload ====================

    @PostMapping
    public Map<String, Object> upload(@RequestParam("file") MultipartFile file,
                                      Authentication authentication,
                                      HttpServletRequest request) throws IOException {
        long userId = ((AuthenticatedUser) authentication.getPrincipal()).id();
        String clientIp = clientIp(request);
        rateLimitService.check("upload:user:" + userId, MAX_UPLOADS_PER_MINUTE, 60, "上传过于频繁，请稍后再试");
        rateLimitService.check("upload:ip:" + clientIp, MAX_UPLOADS_PER_MINUTE * 3, 60, "当前网络上传过于频繁，请稍后再试");

        String filename = file.getOriginalFilename() == null ? "" : file.getOriginalFilename();
        String ext = FileStorageService.extensionOf(filename);
        if (ext.isEmpty() || !ALLOWED_TYPES.contains(ext)) {
            throw BizException.badRequest("不支持的文件类型: " + ext);
        }
        byte[] content = file.getBytes();
        if (content.length > MAX_FILE_SIZE) {
            throw BizException.badRequest("文件过大，最大允许 " + (MAX_FILE_SIZE / 1024 / 1024) + "MB");
        }
        byte[] head = content.length > 2048 ? java.util.Arrays.copyOf(content, 2048) : content;
        String mimeType;
        try {
            mimeType = tika.detect(head);
        } catch (Throwable e) {
            throw new BizException(503, "文件校验服务不可用，请稍后重试");
        }
        boolean mimeOk = startsWithAny(mimeType, ALLOWED_MIME_PREFIXES)
                || ("audio/mp4".equals(mimeType) || "video/mp4".equals(mimeType)) && ext.equals(".m4a");
        if (!mimeOk) {
            throw BizException.badRequest("文件内容类型不匹配: " + mimeType);
        }
        if (ext.equals(".zip") || ext.equals(".rar")
                || "application/zip".equals(mimeType) || "application/x-zip-compressed".equals(mimeType)
                || "application/x-rar".equals(mimeType) || "application/x-rar-compressed".equals(mimeType)) {
            validateArchive(content);
        }

        String saveName = FileStorageService.safeStem(filename) + "_" + randomHex8() + ext;
        Path target = storage.getUploadRoot().resolve(saveName);
        Files.createDirectories(target.getParent());
        Files.write(target, content);

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("url", "/api/files/root/" + saveName);
        out.put("filename", filename);
        return out;
    }

    // ==================== /api/upload/chat-file ====================

    @PostMapping("/chat-file")
    public Map<String, Object> uploadChatFile(@RequestParam("filename") String filename,
                                              Authentication authentication,
                                              HttpServletRequest request) throws IOException {
        long userId = ((AuthenticatedUser) authentication.getPrincipal()).id();
        String clientIp = clientIp(request);
        rateLimitService.check("upload:user:" + userId, MAX_UPLOADS_PER_MINUTE, 60, "上传过于频繁，请稍后再试");
        rateLimitService.check("upload:ip:" + clientIp, MAX_UPLOADS_PER_MINUTE * 3, 60, "当前网络上传过于频繁，请稍后再试");

        String ext = FileStorageService.extensionOf(filename);
        if (ext.isEmpty() || !CHAT_ALLOWED_TYPES.contains(ext)) {
            throw BizException.badRequest("不支持的文件类型: " + ext);
        }
        String declared = request.getHeader("Content-Length");
        if (declared != null && declared.matches("\\d+") && Long.parseLong(declared) > CHAT_FILE_MAX_SIZE) {
            throw new BizException(413, "文件过大，单个文件最大 5GB");
        }

        String saveName = FileStorageService.safeStem(filename) + "_" + randomHex8() + ext;
        Path target = storage.chatFileDir().resolve(saveName);
        Files.createDirectories(target.getParent());
        long size = 0;
        boolean sniffed = false;
        try (InputStream in = request.getInputStream(); OutputStream out = Files.newOutputStream(target)) {
            byte[] buf = new byte[64 * 1024];
            int n;
            while ((n = in.read(buf)) > 0) {
                if (!sniffed) {
                    sniffed = true;
                    byte[] head = n > 2048 ? java.util.Arrays.copyOf(buf, 2048) : java.util.Arrays.copyOf(buf, n);
                    checkChatFileMime(head);
                }
                size += n;
                if (size > CHAT_FILE_MAX_SIZE) {
                    throw new BizException(413, "文件过大，单个文件最大 5GB");
                }
                out.write(buf, 0, n);
            }
        } catch (Exception e) {
            Files.deleteIfExists(target);
            throw e;
        }
        if (size == 0) {
            Files.deleteIfExists(target);
            throw BizException.badRequest("文件为空");
        }

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("url", "/api/files/chat/" + saveName);
        out.put("filename", filename);
        return out;
    }

    // ==================== 内部工具 ====================

    private void checkChatFileMime(byte[] head) {
        String mimeType;
        try {
            mimeType = tika.detect(head);
        } catch (Throwable e) {
            throw new BizException(503, "文件校验服务不可用，请稍后重试");
        }
        if (!startsWithAny(mimeType, CHAT_ALLOWED_MIME_PREFIXES)) {
            throw BizException.badRequest("文件内容类型不匹配: " + mimeType);
        }
    }

    private void validateArchive(byte[] content) {
        if (content.length < 2 || content[0] != 'P' || content[1] != 'K') {
            return;
        }
        int members = 0;
        long total = 0;
        try (ZipInputStream zis = new ZipInputStream(new java.io.ByteArrayInputStream(content))) {
            ZipEntry entry;
            byte[] buf = new byte[8192];
            while ((entry = zis.getNextEntry()) != null) {
                members++;
                if (members > ZIP_MAX_MEMBERS) {
                    throw BizException.badRequest("压缩包内文件数超过限制（最多 " + ZIP_MAX_MEMBERS + " 个）");
                }
                if (entry.isDirectory()) {
                    continue;
                }
                String name = entry.getName().replace('\\', '/');
                if (name.startsWith("/") || ("/" + name + "/").contains("/../")) {
                    throw BizException.badRequest("压缩包包含非法路径，已拒绝");
                }
                // 不能完全信任 ZipEntry.getSize()（可能为 -1），实际读取计数
                long memberSize = 0;
                int n;
                while ((n = zis.read(buf)) > 0) {
                    memberSize += n;
                    if (memberSize > ZIP_MAX_MEMBER_SIZE) {
                        throw BizException.badRequest("压缩包内单个文件过大");
                    }
                }
                total += memberSize;
                if (total > ZIP_MAX_TOTAL_SIZE) {
                    throw BizException.badRequest("压缩包解压后总大小超过限制");
                }
            }
        } catch (BizException e) {
            throw e;
        } catch (Exception e) {
            throw BizException.badRequest("压缩包格式损坏");
        }
    }

    private static boolean startsWithAny(String value, String[] prefixes) {
        if (value == null) {
            return false;
        }
        for (String p : prefixes) {
            if (value.startsWith(p)) {
                return true;
            }
        }
        return false;
    }

    private static String randomHex8() {
        byte[] b = new byte[4];
        RANDOM.nextBytes(b);
        StringBuilder sb = new StringBuilder();
        for (byte x : b) {
            sb.append(String.format("%02x", x));
        }
        return sb.toString();
    }

    private static String clientIp(HttpServletRequest request) {
        String ip = request.getRemoteAddr();
        return ip == null ? "unknown" : ip;
    }
}
