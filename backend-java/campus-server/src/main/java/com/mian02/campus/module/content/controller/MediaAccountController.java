package com.mian02.campus.module.content.controller;

import com.mian02.campus.module.content.service.MediaAdminService;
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

/** 管理端 · 资讯账号管理（/api/admin/media/accounts 的 CRUD 与手动发布）。 */
@RestController
@RequestMapping("/api/admin/media/accounts")
@RequiredArgsConstructor
public class MediaAccountController {

    private final MediaAdminService mediaAdminService;

    @GetMapping
    public List<Map<String, Object>> list(Authentication authentication) {
        FeedController.requireAdmin(authentication);
        return mediaAdminService.listAccounts();
    }

    @PostMapping
    public Map<String, Object> create(@RequestBody Map<String, Object> body, Authentication authentication) {
        FeedController.requireAdmin(authentication);
        return mediaAdminService.createAccount(body);
    }

    @PatchMapping("/{account_id}")
    public Map<String, Object> update(@PathVariable("account_id") int accountId,
                                      @RequestBody Map<String, Object> body,
                                      Authentication authentication) {
        FeedController.requireAdmin(authentication);
        return mediaAdminService.updateAccount(accountId, body);
    }

    @DeleteMapping("/{account_id}")
    public Map<String, Object> delete(@PathVariable("account_id") int accountId,
                                      Authentication authentication) {
        FeedController.requireAdmin(authentication);
        mediaAdminService.deleteAccount(accountId);
        return Map.of("message", "deleted");
    }

    @PostMapping("/{account_id}/publish")
    public Map<String, Object> publish(@PathVariable("account_id") int accountId,
                                       @RequestParam(value = "force", defaultValue = "false") boolean force,
                                       Authentication authentication) {
        FeedController.requireAdmin(authentication);
        return mediaAdminService.publish(accountId, force);
    }
}
