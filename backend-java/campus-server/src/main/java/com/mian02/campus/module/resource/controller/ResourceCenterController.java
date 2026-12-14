package com.mian02.campus.module.resource.controller;

import com.mian02.campus.infra.security.AuthenticatedUser;
import com.mian02.campus.module.resource.service.ResourceCenterService;
import lombok.RequiredArgsConstructor;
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

/** 资源中心（/api/resources 的 items/favorites/track/history/recommend） */
@RestController
@RequestMapping("/api/resources")
@RequiredArgsConstructor
public class ResourceCenterController {

    private final ResourceCenterService service;

    @GetMapping("/items")
    public List<Map<String, Object>> listItems(
            @RequestParam(name = "category", defaultValue = "all") String category,
            @RequestParam(name = "q", defaultValue = "") String q,
            @RequestParam(name = "page", defaultValue = "1") int page,
            @RequestParam(name = "page_size", defaultValue = "10") int pageSize) {
        return service.listItems(category, q, page, pageSize);
    }

    @GetMapping("/favorites")
    public List<Map<String, Object>> listFavorites(Authentication authentication) {
        return service.favorites(principal(authentication).id());
    }

    @PostMapping("/favorites")
    public Map<String, Object> createFavorite(@RequestBody Map<String, Object> body, Authentication authentication) {
        return service.createFavorite(principal(authentication).id(), body);
    }

    @DeleteMapping("/favorites/{fav_id}")
    public Map<String, Object> deleteFavorite(@PathVariable("fav_id") int favId, Authentication authentication) {
        return service.deleteFavorite(principal(authentication).id(), favId);
    }

    @PostMapping("/track")
    public Map<String, Object> track(@RequestBody Map<String, Object> body, Authentication authentication) {
        return service.track(principal(authentication).id(), body);
    }

    @GetMapping("/history")
    public List<Map<String, Object>> history(@RequestParam(name = "limit", defaultValue = "50") int limit,
                                             Authentication authentication) {
        return service.history(principal(authentication).id(), limit);
    }

    @GetMapping("/recommend")
    public List<Map<String, Object>> recommend(@RequestParam(name = "limit", defaultValue = "6") int limit,
                                               Authentication authentication) {
        long userId = principal(authentication).id();
        return service.recommendFor(userId, limit);
    }

    private static AuthenticatedUser principal(Authentication authentication) {
        return (AuthenticatedUser) authentication.getPrincipal();
    }
}
