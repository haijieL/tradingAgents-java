package com.tradingagents.api.repository;

import com.tradingagents.api.entity.GraphCheckpoint;
import org.springframework.data.jpa.repository.JpaRepository;

public interface GraphCheckpointRepository extends JpaRepository<GraphCheckpoint, String> {
}
