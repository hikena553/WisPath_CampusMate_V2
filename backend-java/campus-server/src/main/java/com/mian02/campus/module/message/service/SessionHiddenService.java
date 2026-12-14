package com.mian02.campus.module.message.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.mian02.campus.module.message.entity.MessageSessionHidden;
import com.mian02.campus.module.message.mapper.MessageSessionHiddenMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 会话删除（用户级隐藏）：单聊与群聊共用的一套「隐藏水位」读写
 * （对应 Python app/services/session_hidden.py）。
 *
 * 删除只作用于本人的会话列表，判定标准是消息 id 而非时间：
 * 隐藏时记下该会话最后一条消息的 id，之后出现更大的 id 即视为新消息，会话自动恢复展示。
 */
@Service
@RequiredArgsConstructor
public class SessionHiddenService {

    private final MessageSessionHiddenMapper hiddenMapper;

    /** 当前用户已删除会话的水位（session_key → 删除时刻最后一条消息 id）。 */
    public Map<String, Integer> watermarks(int userId) {
        Map<String, Integer> result = new LinkedHashMap<>();
        for (MessageSessionHidden row : hiddenMapper.selectList(new LambdaQueryWrapper<MessageSessionHidden>()
                .eq(MessageSessionHidden::getUserId, userId))) {
            result.put(row.getSessionKey(), row.getHiddenUptoId() == null ? 0 : row.getHiddenUptoId());
        }
        return result;
    }

    /** 会话是否仍处于已删除状态：水位之后没有更新的消息才算仍未恢复。 */
    public boolean isHidden(Map<String, Integer> watermarks, String sessionKey, int latestId) {
        Integer upto = watermarks.get(sessionKey);
        return (upto == null ? -1 : upto) >= latestId;
    }

    /** 写入 / 更新隐藏水位（重复删除同一会话时刷新水位）。 */
    @Transactional
    public void hide(int userId, String sessionKey, int latestId) {
        MessageSessionHidden row = hiddenMapper.selectOne(new LambdaQueryWrapper<MessageSessionHidden>()
                .eq(MessageSessionHidden::getUserId, userId)
                .eq(MessageSessionHidden::getSessionKey, sessionKey)
                .last("LIMIT 1"));
        if (row != null) {
            row.setHiddenUptoId(latestId);
            hiddenMapper.updateById(row);
            return;
        }
        MessageSessionHidden created = new MessageSessionHidden();
        created.setUserId(userId);
        created.setSessionKey(sessionKey);
        created.setHiddenUptoId(latestId);
        created.setHiddenAt(LocalDateTime.now(ZoneOffset.UTC));
        hiddenMapper.insert(created);
    }
}
