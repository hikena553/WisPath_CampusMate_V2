package com.mian02.campus.infra.security;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.InputStream;
import java.util.Comparator;
import java.util.List;

/**
 * 鉴权矩阵：由 tools/contract/gen_routes.py 从 Python 路由依赖关系导出，
 * 与 FastAPI 的 get_current_user / require_role 一一对应（552 条）。
 * 新接口若未登记则默认要求登录（fail-closed）。
 */
@Component
public class RouteSecurityRules {

    public record Rule(String method, String path, String auth, List<String> roles) {
    }

    private final List<Rule> rules;

    public RouteSecurityRules(ObjectMapper objectMapper) throws IOException {
        ClassPathResource resource = new ClassPathResource("security/route-rules.json");
        if (!resource.exists()) {
            throw new IllegalStateException("缺少 security/route-rules.json，请先运行 tools/contract/gen_routes.py");
        }
        try (InputStream in = resource.getInputStream()) {
            List<Rule> loaded = objectMapper.readValue(in, new TypeReference<List<Rule>>() {
            });
            // 兜底排序：字面量段多者优先，避免 {id} 抢占具体路径
            loaded.sort(Comparator
                    .comparingInt((Rule r) -> -literalSegments(r.path()))
                    .thenComparingInt(r -> -r.path().length())
                    .thenComparing(Rule::path));
            this.rules = List.copyOf(loaded);
        }
    }

    public List<Rule> rules() {
        return rules;
    }

    private static int literalSegments(String path) {
        int n = 0;
        for (String s : path.split("/")) {
            if (!s.isEmpty() && !s.startsWith("{")) {
                n++;
            }
        }
        return n;
    }
}
