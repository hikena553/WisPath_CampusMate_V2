package com.mian02.campus.module.plan.controller;

import com.mian02.campus.infra.security.AuthenticatedUser;
import com.mian02.campus.module.plan.service.StudyRoomService;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/** 自习室（/api/study-room 2 个端点） */
@RestController
@RequestMapping("/api/study-room")
@RequiredArgsConstructor
public class StudyRoomController {

    private final StudyRoomService studyRoomService;

    @PostMapping("/sessions")
    public Map<String, Object> createSession(@RequestBody Map<String, Object> body, Authentication authentication) {
        long userId = ((AuthenticatedUser) authentication.getPrincipal()).id();
        return studyRoomService.createSession(studyRoomService.requireUser(userId), body);
    }

    @GetMapping("/overview")
    public Map<String, Object> overview(@RequestParam(name = "days", defaultValue = "30") int days,
                                        Authentication authentication) {
        long userId = ((AuthenticatedUser) authentication.getPrincipal()).id();
        return studyRoomService.overview(studyRoomService.requireUser(userId), days);
    }
}
