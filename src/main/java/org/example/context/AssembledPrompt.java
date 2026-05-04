package org.example.context;

/**
 * 经预算裁剪后的 system 提示及治理统计。
 */
public record AssembledPrompt(String systemPrompt, int tokenBefore, int tokenAfter, int droppedPairs) {
}
