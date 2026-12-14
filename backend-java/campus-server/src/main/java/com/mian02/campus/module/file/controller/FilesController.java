package com.mian02.campus.module.file.controller;

import com.mian02.campus.common.exception.BizException;
import com.mian02.campus.infra.security.AuthenticatedUser;
import com.mian02.campus.infra.storage.FileStorageService;
import lombok.RequiredArgsConstructor;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.Map;

/**
 * 文件下载鉴权（复刻 Python app/api/files.py）：
 * - /api/files/{category}/{filename}：分类白名单 + 路径校验；branding 公开，其余需登录
 * - /uploads/{*path}：旧 URL 兼容，必须登录
 */
@RestController
@RequiredArgsConstructor
public class FilesController {

    private static final Map<String, String> AUDIO_MEDIA_TYPES = Map.ofEntries(
            Map.entry(".webm", "audio/webm"),
            Map.entry(".m4a", "audio/mp4"),
            Map.entry(".mp3", "audio/mpeg"),
            Map.entry(".wav", "audio/wav"),
            Map.entry(".ogg", "audio/ogg"),
            Map.entry(".opus", "audio/ogg"),
            Map.entry(".aac", "audio/aac"),
            Map.entry(".amr", "audio/amr")
    );

    private final FileStorageService storage;

    @GetMapping("/api/files/{category}/{filename}")
    public ResponseEntity<Resource> download(@PathVariable("category") String category,
                                             @PathVariable("filename") String filename,
                                             Authentication authentication) {
        String subDir = FileStorageService.CATEGORY_DIRS.get(category);
        if (subDir == null) {
            throw BizException.notFound("文件不存在");
        }
        if (!category.equals("branding") && !isLoggedIn(authentication)) {
            throw BizException.unauthorized("未登录或登录已失效");
        }
        Path path = storage.resolveSafe(filename, subDir);
        if (path == null) {
            throw BizException.notFound("文件不存在");
        }
        return buildResponse(path, filename, category.equals("chat"));
    }

    @GetMapping("/uploads/{*path}")
    public ResponseEntity<Resource> downloadLegacy(@PathVariable("path") String path) {
        String rel = path.startsWith("/") ? path.substring(1) : path;
        Path file = storage.resolveSafeRoot(rel);
        if (file == null) {
            throw BizException.notFound("文件不存在");
        }
        return buildResponse(file, file.getFileName().toString(), false);
    }

    private ResponseEntity<Resource> buildResponse(Path path, String filename, boolean forceAttachment) {
        Resource resource = new FileSystemResource(path);
        MediaType mediaType = MediaType.APPLICATION_OCTET_STREAM;
        String lower = filename.toLowerCase();
        for (Map.Entry<String, String> e : AUDIO_MEDIA_TYPES.entrySet()) {
            if (lower.endsWith(e.getKey())) {
                mediaType = MediaType.parseMediaType(e.getValue());
                break;
            }
        }
        if (mediaType.equals(MediaType.APPLICATION_OCTET_STREAM)) {
            mediaType = MediaTypeFactoryHolder.guess(filename);
        }
        ResponseEntity.BodyBuilder builder = ResponseEntity.ok().contentType(mediaType);
        if (forceAttachment) {
            builder.header(HttpHeaders.CONTENT_DISPOSITION,
                    ContentDisposition.attachment().filename(filename, StandardCharsets.UTF_8).build().toString());
        }
        return builder.body(resource);
    }

    private static boolean isLoggedIn(Authentication authentication) {
        return authentication != null
                && authentication.isAuthenticated()
                && !(authentication instanceof AnonymousAuthenticationToken)
                && authentication.getPrincipal() instanceof AuthenticatedUser;
    }

    /** 借用 Spring 的扩展名 → MediaType 映射（无第三方依赖） */
    private static final class MediaTypeFactoryHolder {
        static MediaType guess(String filename) {
            return org.springframework.http.MediaTypeFactory.getMediaType(filename)
                    .orElse(MediaType.APPLICATION_OCTET_STREAM);
        }
    }
}
