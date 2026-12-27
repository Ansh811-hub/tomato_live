package com.tomato.tomato_live.support;

import java.util.List;
import java.util.Map;

public interface LlmProvider {

    LlmResponse chat(List<Map<String, Object>> messages, List<Map<String, Object>> tools);

    record LlmToolCall(String id, String name, String argumentsJson) {
    }

    record LlmResponse(String content, List<LlmToolCall> toolCalls) {
        public boolean hasToolCalls() {
            return toolCalls != null && !toolCalls.isEmpty();
        }
    }
}
