package com.mian02.campus.module.campus.controller;

import com.mian02.campus.common.exception.BizException;
import com.mian02.campus.infra.security.AuthenticatedUser;
import com.mian02.campus.module.campus.service.ArticleReaderService;
import com.mian02.campus.module.campus.service.CampusArticleAssistService;
import com.mian02.campus.module.campus.service.CampusEmbedService;
import com.mian02.campus.module.campus.service.CampusService;
import com.mian02.campus.module.campus.service.CampusSocialService;
import com.mian02.campus.module.content.entity.CampusScenery;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/**
 * 校园资讯 17 个接口：景点/图集/公告/印象（公开）+ 阅读器/原页渲染 + 资讯互动。
 * 路径与 Python 端逐条一致（/api/campus/*）。
 */
@RestController
@RequestMapping("/api/campus")
@RequiredArgsConstructor
public class CampusController {

    private final CampusService campusService;
    private final CampusSocialService socialService;
    private final CampusEmbedService embedService;
    private final CampusArticleAssistService assistService;

    public record UrlRequest(String url) {
    }

    public record CommentCreateRequest(String url, String content) {
    }

    public record RepostRequest(String url, String content) {
    }

    // ==================== 公开数据 ====================

    @GetMapping("/sceneries")
    public List<CampusScenery> sceneries(@RequestParam(value = "area", required = false) String area) {
        return campusService.listSceneries(area);
    }

    @GetMapping("/gallery")
    public List<Map<String, Object>> gallery() {
        return campusService.listGallery();
    }

    @GetMapping("/announcements")
    public List<Map<String, Object>> announcements(Authentication authentication) {
        return campusService.listAnnouncements(userId(authentication));
    }

    @GetMapping("/impression")
    public List<Map<String, Object>> impression(Authentication authentication) {
        return campusService.listImpression(userId(authentication));
    }

    // ==================== 阅读器 / 原页渲染 ====================

    @GetMapping("/reader")
    public Map<String, Object> reader(@RequestParam("url") String url) {
        return campusService.readArticle(url);
    }

    /** 正文底部 AI 摘要卡：LLM 优先，本地抽取降级，结果缓存并定时预热。 */
    @GetMapping("/reader/summary")
    public Map<String, Object> readerSummary(@RequestParam("url") String url) {
        return assistService.summary(url);
    }

    /** 正文底部全文译文卡：逐段中英对照，自动识别源语言，可指定 target_lang(zh/en)。 */
    @PostMapping("/reader/translate")
    public Map<String, Object> readerTranslate(@RequestBody Map<String, Object> body) {
        Object u = body.get("url");
        String url = u == null ? "" : String.valueOf(u);
        Object tl = body.get("target_lang");
        if (tl == null) {
            tl = body.get("targetLang");
        }
        String targetLang = tl == null ? null : String.valueOf(tl);
        return assistService.translate(url, targetLang);
    }

    @GetMapping("/embed")
    public ResponseEntity<String> embed(@RequestParam("url") String url) {
        campusService.requireUrlShape(url);
        if (!isAllowed(url)) {
            throw BizException.badRequest("仅支持校内站点链接");
        }
        HttpHeaders headers = new HttpHeaders();
        headers.set(HttpHeaders.CACHE_CONTROL, "no-store");
        headers.set("Content-Security-Policy", CampusEmbedService.CSP);
        headers.setContentType(MediaType.valueOf("text/html;charset=UTF-8"));
        try {
            return ResponseEntity.ok().headers(headers).body(embedService.buildEmbedHtml(url));
        } catch (ArticleReaderService.PageFetchException e) {
            // 给 iframe 一张可读的错误页（而不是一坨 JSON），父页面据桥接消息切到错误态
            return ResponseEntity.status(HttpStatus.BAD_GATEWAY).headers(headers)
                    .body(embedService.buildEmbedErrorHtml(url, "页面抓取失败：" + e.getMessage()));
        } catch (Exception e) {
            return ResponseEntity.status(HttpStatus.BAD_GATEWAY).headers(headers)
                    .body(embedService.buildEmbedErrorHtml(url, "页面解析失败，可切换纯净正文查看"));
        }
    }

    /** 与 reader 服务同一套白名单判断（controller 只做入参拦截，不直接碰 mapper）。 */
    private boolean isAllowed(String url) {
        return campusService.isAllowedUrl(url);
    }

    // ==================== 资讯互动 ====================

    @GetMapping("/interactions")
    public Map<String, Object> interactions(
            @RequestParam(value = "urls", required = false) List<String> urls,
            Authentication authentication) {
        return socialService.interactions(urls, userId(authentication));
    }

    @GetMapping("/articles/favorites")
    public List<Map<String, Object>> favorites(
            @RequestParam(value = "limit", defaultValue = "60") int limit,
            Authentication authentication) {
        return socialService.favorites(userId(authentication), limit);
    }

    @GetMapping("/articles/detail")
    public Map<String, Object> detail(@RequestParam("url") String url, Authentication authentication) {
        return campusService.articleDetail(url, userId(authentication));
    }

    @GetMapping("/articles/comments")
    public List<Map<String, Object>> comments(@RequestParam("url") String url,
                                              @RequestParam(value = "page", defaultValue = "1") int page,
                                              @RequestParam(value = "page_size", defaultValue = "50") int pageSize,
                                              Authentication authentication) {
        return socialService.comments(url, page, pageSize, userId(authentication));
    }

    @PostMapping("/articles/comments")
    public Map<String, Object> createComment(@RequestBody CommentCreateRequest request,
                                             Authentication authentication) {
        return socialService.createComment(request.url(), request.content(), userId(authentication));
    }

    @DeleteMapping("/articles/comments/{comment_id}")
    public Map<String, Object> deleteComment(@PathVariable("comment_id") int commentId,
                                             Authentication authentication) {
        return socialService.deleteComment(commentId, userId(authentication));
    }

    @PostMapping("/articles/like")
    public Map<String, Object> like(@RequestBody UrlRequest request, Authentication authentication) {
        return socialService.toggleLike(request.url(), userId(authentication));
    }

    @PostMapping("/articles/favorite")
    public Map<String, Object> favorite(@RequestBody UrlRequest request, Authentication authentication) {
        return socialService.toggleFavorite(request.url(), userId(authentication));
    }

    @PostMapping("/articles/repost")
    public Map<String, Object> repost(@RequestBody RepostRequest request, Authentication authentication) {
        return socialService.repost(request.url(), request.content(), userId(authentication));
    }

    private static long userId(Authentication authentication) {
        if (authentication == null || authentication.getPrincipal() == null) {
            throw BizException.unauthorized("未登录或登录已失效");
        }
        return ((AuthenticatedUser) authentication.getPrincipal()).id();
    }
}
