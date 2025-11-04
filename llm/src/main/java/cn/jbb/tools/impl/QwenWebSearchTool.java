package cn.jbb.tools.impl;

import cn.jbb.exception.LlmException; //
import cn.jbb.tools.ToolStrategy; //
import com.alibaba.dashscope.aigc.generation.Generation; //
import com.alibaba.dashscope.aigc.generation.GenerationParam;
import com.alibaba.dashscope.aigc.generation.GenerationResult;
import com.alibaba.dashscope.tools.FunctionDefinition;
import com.alibaba.dashscope.tools.ToolBase; //
import com.alibaba.dashscope.tools.ToolFunction; //

import com.google.gson.JsonObject;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.stereotype.Component;

/**
 * 工具实现 1: 阿里 Qwen 的 WebSearch (MCP)
 * (已修正所有 .query() 和 ToolFunction 错误)
 *
 * @author hull
 * @since 2025/11/04
 */
@Component
@ConditionalOnBean(Generation.class)
public class QwenWebSearchTool implements ToolStrategy {

    private static final Logger log = LoggerFactory.getLogger(QwenWebSearchTool.class);
    public static final String TOOL_NAME = "WebSearch"; //

    private final Generation generationClient;
    private final ToolBase toolDefinition;

    @Autowired
    public QwenWebSearchTool(Generation generationClient) {
        this.generationClient = generationClient;
        this.toolDefinition = buildToolDefinition();
    }

    @Override
    public String getToolName() {
        return TOOL_NAME;
    }

    @Override
    public ToolBase getToolDefinition() {
        return this.toolDefinition;
    }

    @Override
    public String execute(JsonObject arguments) {
        String query = arguments.get("query").getAsString();
        log.debug("Tool [WebSearch] N 正在执行, query: {}", query);

        // 【修正 1】: .query(query) -> .prompt(query)
        GenerationParam param = GenerationParam.builder()
                .model(TOOL_NAME)
                .prompt(query) // (使用 prompt 传递查询)
                .build();

        try {
            GenerationResult result = generationClient.call(param);

            if (result.getOutput() != null && !result.getOutput().getChoices().isEmpty()) {
                String content = result.getOutput().getChoices().get(0).getMessage().getContent();
                log.debug("Tool [WebSearch] 执行完毕, result (截断): {}", content.substring(0, Math.min(content.length(), 100)));
                return content;
            } else {
                log.error("Tool [WebSearch] 调用成功但返回为空, RequestId: {}", result.getRequestId());
                return "搜索服务返回为空";
            }
        } catch (Exception e) {
            log.error("Tool [WebSearch] 调用异常: {}", e.getMessage(), e);
            throw new LlmException("Tool [WebSearch] 执行异常: " + e.getMessage(), e); //
        }
    }

    private ToolBase buildToolDefinition() {
        JsonObject properties = new JsonObject();
        properties.addProperty("query", "{\"type\": \"string\", \"description\": \"用于搜索的关键词或问题\"}");

        FunctionDefinition webSearchFunction = FunctionDefinition.builder()
                .name(TOOL_NAME)
                .description( //
                        "基于通义实验室 Text-Embedding...")
                .parameters(properties)
                .build();

        // 【修正 2】: new ToolFunction() -> ToolFunction.builder()
        return ToolFunction.builder()
                .function(webSearchFunction)
                .build();
    }
}