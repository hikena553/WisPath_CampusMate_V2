package com.mian02.campus.module.content.controller;

import com.mian02.campus.common.exception.BizException;
import com.mian02.campus.infra.security.AuthenticatedUser;
import com.mian02.campus.module.content.service.FeedService;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/**
 * 外部资讯中心（/api/feeds 共 9 个端点，其中抓取管道 POST /api/feeds/refresh 仍留 Python 侧）。
 * 本控制器覆盖：资讯流、移动端资讯分类、资讯源查询与增删改。
 */
@RestController
@RequestMapping("/api/feeds")
@RequiredArgsConstructor
public class FeedController {

    private final FeedService feedService;

    @GetMapping
    public List<Map<String, Object>> list(@RequestParam(value = "source_type", defaultValue = "all") String sourceType,
                                          @RequestParam(value = "account_id", required = false) Integer accountId,
                                          @RequestParam(value = "limit", defaultValue = "20") int limit,
                                          @RequestParam(value = "q", defaultValue = "") String q,
                                          Authentication authentication) {
        AuthenticatedUser user = principal(authentication);
        boolean admin = isAdmin(authentication);
        Integer userId = !admin && user != null ? (int) user.id() : null;
        return feedService.list(admin, userId, sourceType, accountId, limit, q);
    }

    @GetMapping("/accounts")
    public List<Map<String, Object>> accounts() {
        return feedService.listAccounts();
    }

    @GetMapping("/sources")
    public List<Map<String, Object>> sources(@RequestParam(value = "source_type", defaultValue = "all") String sourceType,
                                             Authentication authentication) {
        requireAdmin(authentication);
        return feedService.listSources(sourceType);
    }

    @PostMapping("/sources")
    public Map<String, Object> createSource(@RequestBody Map<String, Object> body, Authentication authentication) {
        requireAdmin(authentication);
        return feedService.createSource(body, false);
    }

    @PatchMapping("/sources/{source_id}")
    public Map<String, Object> updateSource(@PathVariable("source_id") int sourceId,
                                            @RequestBody Map<String, Object> body,
                                            Authentication authentication) {
        requireAdmin(authentication);
        return feedService.updateSource(sourceId, body, false);
    }

    @DeleteMapping("/sources/{source_id}")
    public Map<String, Object> deleteSource(@PathVariable("source_id") int sourceId, Authentication authentication) {
        requireAdmin(authentication);
        return feedService.deleteSource(sourceId, false);
    }

    static boolean isAdmin(Authentication authentication) {
        Object principal = authentication == null ? null : authentication.getPrincipal();
        if (!(principal instanceof AuthenticatedUser user)) {
            return false;
        }
        return user.role() != null && "ADMIN".equalsIgnoreCase(user.role());
    }

    static AuthenticatedUser principal(Authentication authentication) {
        Object principal = authentication == null ? null : authentication.getPrincipal();
        return principal instanceof AuthenticatedUser user ? user : null;
    }

    static void requireAdmin(Authentication authentication) {
        if (!isAdmin(authentication)) {
            throw BizException.forbidden("权限不足");
        }
    }
}
