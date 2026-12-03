package com.tradingagents.api.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;

import java.util.List;

public record AnalysisRequest(
        @NotBlank(message = "股票代码不能为空")
        @Pattern(regexp = "^(\\d{6}|[Hh][Kk]\\d{4,5})$", message = "股票代码格式：A股6位数字 或 HK+4~5位数字")
        String stockCode,

        Integer klineDays,  // 可选，默认120

        List<String> enabledAgents  // 可选，null或空=全部启用；按 pipeline_node.nodeKey 过滤
) {
    public int getKlineDaysOrDefault() {
        return klineDays != null && klineDays > 0 ? klineDays : 120;
    }
}
