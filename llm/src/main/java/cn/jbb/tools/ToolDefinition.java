package cn.jbb.tools;

import com.fasterxml.jackson.databind.JsonNode;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.Set;

/**
 * 工具定义结构（内部中立）
 * 描述一个工具的元数据，可用于转换成不同厂商的工具 Schema。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ToolDefinition {
    private String toolName; // 工具名称
    private String description; // 工具描述
    private JsonNode properties; // 工具接受的参数属性（JSON Schema 形式）
    private Set<String> required; // 必填字段集合
}
