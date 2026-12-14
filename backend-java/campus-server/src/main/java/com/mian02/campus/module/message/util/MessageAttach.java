package com.mian02.campus.module.message.util;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.util.Set;

/**
 * 聊天消息展示口径（对应 Python app/utils/message_attach.py）。
 *
 * 附件消息是一条文本消息，content 存 JSON：
 * {"type": "image|voice|file", "text": "文件名", "url": "/api/files/...", "duration": 3}
 * 任何按「人」展示 content 的地方（会话摘要、文件页）都必须先过这里，
 * 别把原始 JSON 甩给用户看。
 */
public final class MessageAttach {

    /** 与 /files 聚合口径一致：只认这三种附件类型 */
    public static final Set<String> ATTACHMENT_TYPES = Set.of("file", "image", "voice");

    /** 会话摘要最多展示字符数（与原 last_msg.content[:80] 对齐） */
    private static final int PREVIEW_LIMIT = 80;

    private static final ObjectMapper JSON = new ObjectMapper();

    private MessageAttach() {
    }

    public record Attachment(String type, String text, String url, int duration) {
    }

    /** 解析附件消息，非附件（含普通文本、坏 JSON）返回 null。 */
    public static Attachment parse(String content) {
        if (content == null || !content.startsWith("{")) {
            return null;
        }
        JsonNode data;
        try {
            data = JSON.readTree(content);
        } catch (Exception e) {
            return null;
        }
        if (data == null || !data.isObject()) {
            return null;
        }
        JsonNode typeNode = data.get("type");
        if (typeNode == null || !typeNode.isTextual() || !ATTACHMENT_TYPES.contains(typeNode.asText())) {
            return null;
        }
        JsonNode urlNode = data.get("url");
        // 只认站内相对地址：javascript: / data: 这类伪协议一旦被文件页拼成 <a href> 就是注入点
        if (urlNode == null || !urlNode.isTextual()) {
            return null;
        }
        String url = urlNode.asText();
        if (!url.startsWith("/") || url.startsWith("//")) {
            return null;
        }
        JsonNode textNode = data.get("text");
        String text = textNode != null && textNode.isTextual() ? textNode.asText() : "";
        JsonNode durationNode = data.get("duration");
        int duration = durationNode != null && durationNode.isNumber() ? durationNode.asInt() : 0;
        return new Attachment(typeNode.asText(), text, url, duration);
    }

    /** 语音时长口径：`3″` / `1′05″`（与会话里看到的语音条一致） */
    public static String formatDuration(int seconds) {
        int value = Math.max(0, seconds);
        if (value < 60) {
            return value + "″";
        }
        return (value / 60) + "′" + String.format("%02d", value % 60) + "″";
    }

    /** 会话列表 / 摘要用的一句话预览：附件转「[图片]」「[语音 3″]」「[文件] xxx」，文本截断。 */
    public static String previewOf(String content) {
        if (content == null || content.isEmpty()) {
            return "";
        }
        Attachment attach = parse(content);
        if (attach != null) {
            if ("image".equals(attach.type())) {
                return "[图片]";
            }
            if ("voice".equals(attach.type())) {
                return "[语音 " + formatDuration(attach.duration()) + "]";
            }
            return ("[文件] " + attach.text()).trim();
        }
        return content.length() > PREVIEW_LIMIT ? content.substring(0, PREVIEW_LIMIT) : content;
    }
}
