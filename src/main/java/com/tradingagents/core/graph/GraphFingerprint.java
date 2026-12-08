package com.tradingagents.core.graph;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;

/**
 * 建图拓扑指纹：对 {@link PipelineService#loadStageSpecs} 产出的 StageSpec 列表取
 * SHA-256（hex64）。run 开始时落 {@code analysis_report.graph_fingerprint}，resume 前
 * 与当前建图重算值比对，不一致拒绝续跑（pipeline_node 热更新/enabledAgents 变更导致
 * 图形状变化）。只描述图形状：模型/温度/提示词模板内容变更不影响指纹。
 */
public final class GraphFingerprint {

    private GraphFingerprint() {
    }

    public static String of(List<StageSpec> specs) {
        StringBuilder canonical = new StringBuilder();
        for (StageSpec spec : specs) {
            canonical.append(spec.index()).append('|')
                    .append(spec.id()).append('|')
                    .append(spec.phaseName()).append('|')
                    .append(spec.mode()).append('|')
                    .append(String.join(",", spec.nodeIds())).append('|')
                    .append(spec.maxRounds()).append('\n');
        }
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(canonical.toString().getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }
}
