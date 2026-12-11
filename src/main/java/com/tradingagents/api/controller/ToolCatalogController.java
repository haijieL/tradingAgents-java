package com.tradingagents.api.controller;

import com.tradingagents.tools.registry.ToolRegistry;
import com.tradingagents.tools.registry.ToolSpec;
import org.springframework.web.bind.annotation.CrossOrigin;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 工具花名册查询 API
 */
@RestController
@RequestMapping("/api/tools")
@CrossOrigin(origins = "*")
public class ToolCatalogController {

    private final ToolRegistry registry;

    public ToolCatalogController(ToolRegistry registry) {
        this.registry = registry;
    }

    /** 全量工具目录（元数据，不含执行体），按分类排序；可按分类过滤 */
    @GetMapping
    public List<ToolSpec> catalog(@RequestParam(required = false) String category) {
        return registry.catalog().stream()
                .filter(spec -> category == null || category.isBlank() || spec.category().equals(category))
                .toList();
    }
}
