package com.tradingagents.api.entity;

import jakarta.persistence.*;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * SAA 图执行 checkpoint 持久化：每线程单行 upsert，保存最新 checkpoint。
 * thread_id 由调用方按域约定（分析 {@code analysis-{reportId}} / 对话 {@code chat-{sessionId}}）；
 * 写失败由 {@code DbCheckpointSaver} 降级告警不中断主流程。
 */
@Data
@Entity
@Table(name = "graph_checkpoint")
public class GraphCheckpoint {

    @Id
    @Column(name = "thread_id", length = 64, nullable = false)
    private String threadId;

    @Column(name = "checkpoint_json", columnDefinition = "TEXT", nullable = false)
    private String checkpointJson;

    @Column(name = "updated_at", nullable = false)
    private LocalDateTime updatedAt;

    @PrePersist
    @PreUpdate
    void stampUpdatedAt() {
        updatedAt = LocalDateTime.now();
    }
}
