package com.mian02.campus.module.system.controller;

import com.mian02.campus.module.system.service.XiqueService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * 喜鹊儿（青果教务）课表同步接口（对应 Python app/api/admin/xique.py）：
 * 路由鉴权由 route-rules.json 限定为管理员。
 */
@RestController
@RequiredArgsConstructor
public class XiqueController {

    private final XiqueService xiqueService;

    public record XiqueConfigBody(String root_url, String username, String password,
                                  Integer school_year, Integer term) {
    }

    public record XiqueSyncBody(String root_url, String username, String password,
                                Integer school_year, Integer term) {
    }

    @GetMapping("/api/admin/courses/xique/config")
    public Map<String, Object> getConfig() {
        return xiqueService.getConfig();
    }

    @PostMapping("/api/admin/courses/xique/config")
    public Map<String, Object> saveConfig(@RequestBody(required = false) XiqueConfigBody body) {
        XiqueConfigBody data = body == null ? new XiqueConfigBody("", "", "", 0, 0) : body;
        return xiqueService.saveConfig(data.root_url(), data.username(), data.password(),
                data.school_year(), data.term());
    }

    @PostMapping("/api/admin/courses/sync/xique")
    public Map<String, Object> sync(@RequestBody(required = false) XiqueSyncBody body) {
        XiqueSyncBody data = body == null ? new XiqueSyncBody(null, null, null, null, null) : body;
        try {
            return xiqueService.sync(data.root_url(), data.username(), data.password(),
                    data.school_year(), data.term());
        } catch (XiqueService.XqeLoginException e) {
            throw com.mian02.campus.common.exception.BizException.badRequest("喜鹊儿登录失败：" + e.getMessage());
        } catch (XiqueService.XqeNetworkException e) {
            throw new com.mian02.campus.common.exception.BizException(502, "教务网络异常：" + e.getMessage());
        } catch (XiqueService.XqeParseException e) {
            throw new com.mian02.campus.common.exception.BizException(502, "课表解析失败：" + e.getMessage());
        }
    }
}
