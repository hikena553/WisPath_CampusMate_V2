package com.mian02.campus.module.ai.service;

import com.mian02.campus.common.exception.BizException;
import com.mian02.campus.module.user.entity.User;
import com.mian02.campus.module.user.mapper.UserMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/**
 * Agent 控制器专用的当前用户加载入口：
 * 控制器不直接依赖 Mapper（ArchUnit 约束），统一在这里取用户实体。
 */
@Service
@RequiredArgsConstructor
public class AgentAccountService {

    private final UserMapper userMapper;

    public User getUser(int userId) {
        User user = userMapper.selectById(userId);
        if (user == null) {
            throw BizException.unauthorized("用户不存在");
        }
        return user;
    }
}
