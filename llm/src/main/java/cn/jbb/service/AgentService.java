package cn.jbb.service;

import cn.jbb.agent.AgentStrategy;
import cn.jbb.config.LlmProperties;
import cn.jbb.config.RouterConfig;
import cn.jbb.core.LlmRequest;
import cn.jbb.core.LlmResponse;
import cn.jbb.core.LlmVendor;
import cn.jbb.core.dto.RouterResult;
import cn.jbb.exception.LlmException;
import cn.jbb.factory.AgentStrategyFactory;
import cn.jbb.factory.ToolStrategyFactory;
import cn.jbb.tools.ToolDefinition;
import cn.jbb.tools.ToolStrategy;
import com.alibaba.dashscope.utils.JsonUtils;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Agent 智能对话服务 ("总调度室")
 * 负责：收到请求 -> 找到厂商实现类 -> 执行对话/工具调用 -> 记录全链路日志。
 */
@Slf4j
public class AgentService {
    private final AgentStrategyFactory factory;

    private final ToolStrategyFactory toolFactory; // 用于直接执行工具
    private final LlmProperties llmProperties;    // 用于获取 Router 配置
    private final ObjectMapper objectMapper;      // 用于 JSON 解析
    private final RouterConfig routerConfig;

    public AgentService(AgentStrategyFactory factory,
                        ToolStrategyFactory toolFactory,
                        LlmProperties llmProperties,
                        RouterConfig routerConfig,
                        ObjectMapper objectMapper) {
        this.factory = factory;
        this.toolFactory = toolFactory;
        this.llmProperties = llmProperties;
        this.objectMapper = objectMapper;
        this.routerConfig = routerConfig;
    }

    /**
     * 核心聊天方法，处理 Agent 逻辑和全链路追踪。
     * @param vendor LLM 厂商标识
     * @param request LLM 请求内容
     * @param toolNames 允许使用的工具列表
     * @return 统一的 LlmResponse，包含计时信息。
     */
    public LlmResponse chat(LlmVendor vendor, LlmRequest request, List<String> toolNames) {
        long startTotalTime = System.currentTimeMillis(); // 记录总请求开始时间

        try {
            // 1. 获取厂商策略实现类
            AgentStrategy implementation = factory.getStrategy(vendor);

            // 2. 执行 Agent 逻辑
            LlmResponse response = implementation.chatWithTools(request, toolNames);

            long endTotalTime = System.currentTimeMillis();
            long totalDuration = endTotalTime - startTotalTime; // 全链路耗时

            // 提取 LLM 和 MCP 时间，默认 0L
            Long llmTime = response.getLlmCallTimeMs() != null ? response.getLlmCallTimeMs() : 0L;
            Long mcpTime = response.getMcpCallTimeMs() != null ? response.getMcpCallTimeMs() : 0L;

            // 仅计算 Token 消耗
            Long totalTokens = response.getUsage() != null ? response.getUsage().getTotalTokens() : 0L;

            // 记录全链路追踪日志
            String logMsg = String.format("Agent 调用完成. 厂商: [%s], 模型: [%s]. " +
                            "全链路总耗时: %dms (LLM调用: %dms, MCP执行: %dms). " +
                            "Token消耗: %d",
                    vendor,
                    request.getModel(),
                    totalDuration,
                    llmTime,
                    mcpTime,
                    totalTokens);

            log.info(logMsg);

            if (response.getMessage() != null) {
                log.info("Agent 响应内容: {}", response.getMessage().getContent());
            }
            return response;

        } catch (LlmException e) {
            log.error("Agent 业务异常. 厂商: [{}], 模型: [{}], 错误信息: {}", vendor, request.getModel(), e.getMessage());
            throw e;
        } catch (Exception e) {
            log.error("Agent 系统未知错误", e);
            throw new LlmException("调用 Agent 服务时发生未知错误: " + e.getMessage(), e);
        }
    }


    public LlmResponse chatNew(LlmVendor vendor, LlmRequest request, List<String> toolNames) {
        long startTotalTime = System.currentTimeMillis();

        // 0. 检查是否开启 Router 模式 (可以在 application.yml 中配置开关)
        // 假设我们在 properties 里加了一个 enableRouter
        boolean enableRouter = routerConfig.isEnabled();

        if (enableRouter && toolNames != null && !toolNames.isEmpty()) {
            try {
                String userInput = "";
                if (request.getMessages().isEmpty()){
                    log.info("chatNew request.getMessages().isEmpty() 用户输入为空");
                    throw new LlmException("chatNew request.getMessages().isEmpty()");
                }

                List<LlmRequest.Message> messages = new ArrayList<>(request.getMessages());
                if (request.getMessages().size() > 1) {
                    messages.remove(0);
                }
                userInput = request.getMessages().get(request.getMessages().size()-1).getContent();
                // 1. === Router 阶段 ===
                // 调用小模型判断是否需要使用工具
                RouterResult routerResult = runRouterAnalysis(messages, toolNames);

                if (routerResult != null && routerResult.hasToolCalls()) {
                    log.info("🚀 [Router] 命中多个工具调用，数量: {}", routerResult.getToolCalls().size());

                    long toolStart = System.currentTimeMillis();
                    // 1. 使用并行流执行所有工具调用
                    List<String> results = routerResult.getToolCalls().parallelStream().map(call -> {
                        String output = executeToolDirectly(call.getToolName(), call.getToolArgs());
                        return String.format("工具【%s】的结果：\n%s", call.getToolName(), output);
                    }).collect(java.util.stream.Collectors.toList());

                    // 2. 汇总所有工具输出
                    String combinedToolOutput = String.join("\n\n", results);
                    log.info("所有工具的输出：{}",combinedToolOutput);
                    long toolCost = System.currentTimeMillis() - toolStart;

                    // 3. === 总结阶段 ===
                    // 欺骗主模型：不传 toolNames，而是把工具结果作为 Prompt 的一部分传进去
                    // 这样主模型只会把它当做普通问答，不会再次尝试调用工具，节省 Token 和时间
                    String newPrompt = buildMultiToolSummaryPrompt(userInput, combinedToolOutput);

                    // 构造新的请求 (替换用户输入为包含了上下文的 Prompt)
                    String s = request.getMessages().get(0).getContent() + newPrompt;
                    request.getMessages().get(0).setContent(s);
                    LlmRequest summaryRequest = LlmRequest.builder()
                            .model(request.getModel()) // 依然使用主模型进行总结
//                            .userInput(newPrompt)      // 注入了工具结果的 Prompt
                            .messages(request.getMessages()) // 保持历史上下文
                            .temperature(request.getTemperature())
                            .build();

                    // 调用主模型 (注意：传入空的 toolNames，禁止主模型再思考工具)
                    LlmResponse response = factory.getStrategy(vendor).chatWithTools(summaryRequest, Collections.emptyList());

                    // 补全计时信息
                    response.setMcpCallTimeMs(toolCost);
                    return response;
                }

                log.info("👻 [Router] 判断无需调用工具，转入主流程。");

            } catch (Exception e) {
                log.error("[Router] 执行异常，降级回主模型自动规划", e);
                // 异常降级：继续往下走，让主模型自己去决定
            }
        }

        // 4. === 常规阶段 (兜底/无工具) ===
        // 如果 Router 没命中，或者 Router 报错，或者没开启 Router，则走原有逻辑
        AgentStrategy implementation = factory.getStrategy(vendor);
        return implementation.chatWithTools(request, toolNames);
    }
    /**
     * 调用小模型进行意图分析
     */
    private RouterResult runRouterAnalysis(List<LlmRequest.Message> userQuery, List<String> availableTools) {
        log.info("runRouterAnalysis 开始小模型分析");
        // 1. 构造 Router 的 System Prompt
        // 动态拼装可用工具列表，让 Router 知道有哪些工具可选
        String toolDesc = availableTools.toString();
        List<ToolDefinition> specificToolDefinitions = toolFactory.getSpecificToolDefinitions(availableTools);
        StringBuilder stringBuilder = new StringBuilder();
        if (!specificToolDefinitions.isEmpty()){
            for (ToolDefinition definition : specificToolDefinitions) {
                stringBuilder.append(definition.getToolName()).append(":").append(definition.getDescription()).append("\n")
                        .append(" -参数：").append(definition.getProperties()).append("\n")
                        .append(" -必传参数：").append(definition.getRequired()).append("\n");
            }
        }
        String systemPrompt =
                "你是一个高速工具路由助手。你的任务是判断用户是否可以直接通过调用工具解决问题，并给出调用指令。\n" +
                        "请严格遵守以下规则，并只输出 JSON 格式结果。\n" +
                        "- 如果用户询问位置（如“怎么去”、“在哪里”），则调用DeptFloorInfoTool:查询科室位置 \n" +
                        "- 如果用户询问要看什么科室，且没有其他对话，不要调用DoctorScheduleInfoTool:查询科室医生、专科信息。\n" +
                        "- 如果用户询问要看什么科室、挂什么号，但是科室不支持线上挂号，不要调用DoctorScheduleInfoTool:查询科室医生、专科信息。\n" +
                        "- 如果用户有提供了就诊时间（例如“周一”、“周三”、“明天”等）并且之前有症状描述和患者要看的科室且可以挂号，则调用DoctorScheduleInfoTool:查询科室医生、专科信息。\n" +
                        "- 如果用户描述症状有失血”、\"昏迷\"等等会危及到生命的情况，不要调用DoctorScheduleInfoTool:查询科室医生、专科信息。\n" +
                        "- 你需要根据上下文推荐的科室\n" +
                        "以下为支持使用的工具：\n" +
                        stringBuilder + "\n" +
                        "如果需要调用，请严格输出如下JSON格式，不要输出任何Markdown标记或废话：\n" +
                        "{\n" +
                        "  \"intent\": \"用户意图\",\n" +
                        "  \"toolCalls\": [\n" +
                        "    {\"toolName\": \"工具1\", \"toolArgs\": \"{\\\"参数\\\": \\\"值\\\"}\"},\n" +
                        "    {\"toolName\": \"工具2\", \"toolArgs\": \"{\\\"参数\\\": \\\"值\\\"}\"}\n" +
                        "  ]\n" +
                        "}\n" +
                        "如果没有需要调用的工具，toolCalls 请输出空数组 []。";

        // 2. 构造请求
        // 这里我们可以复用 AgentStrategy，但强制指定使用一个小模型 (如 qwen-turbo)
        // 假设我们在 LlmProperties 里配置了 routerModel = "qwen-turbo"
        String routerModelName = "qwen3-next-80b-a3b-instruct"; // 或者从 config 读取
        LlmRequest.Message message = new LlmRequest.Message();
        message.setContent(systemPrompt);
        message.setRole("system");
        List<LlmRequest.Message> message1 = new ArrayList<>(List.of(message));
        message1.addAll(userQuery);
        LlmRequest.Message messageUser = new LlmRequest.Message();
//        messageUser.setContent(userQuery);
//        messageUser.setRole("user");
        LlmRequest routerRequest = LlmRequest.builder()
                .model(routerModelName)
//                .userInput(systemPrompt + "\n\n用户输入: " + userQuery)
                .messages(message1) //
                .temperature(0.7)
                .build();
        log.info("runRouterAnalysis 小模型判断是否使用工具请求参数：{}", JsonUtils.toJson(routerRequest));
        try {
            // 调用阿里/腾讯/OpenAI 的策略来执行 Router 请求 (复用基础设施)
            // 这里假设 Router 也用阿里
            LlmResponse response = factory.getStrategy(LlmVendor.ALIBABA).chatWithTools(routerRequest, Collections.emptyList());

            String content = response.getMessage().getContent();
            log.debug("[Router] 原始响应: {}", content);

            // 清洗 Markdown (```json ... ```)
            String json = cleanJson(content);
            return objectMapper.readValue(json, RouterResult.class);

        } catch (Exception e) {
            log.warn("[Router] 解析失败: {}", e.getMessage());
            return null;
        }
    }

    /**
     * 调用小模型进行意图分析
     */
    private RouterResult runRouterAnalysisCommon(LlmVendor vendor, LlmRequest request,List<LlmRequest.Message> userQuery, List<String> availableTools) {
        log.info("runRouterAnalysis 开始小模型分析");
        // 1. 构造 Router 的 System Prompt
        // 动态拼装可用工具列表，让 Router 知道有哪些工具可选
        List<ToolDefinition> specificToolDefinitions = toolFactory.getSpecificToolDefinitions(availableTools);
        StringBuilder stringBuilder = new StringBuilder();
        if (!specificToolDefinitions.isEmpty()){
            for (ToolDefinition definition : specificToolDefinitions) {
                stringBuilder.append(definition.getToolName()).append(":").append(definition.getDescription()).append("\n")
                        .append(" -参数：").append(definition.getProperties()).append("\n")
                        .append(" -必传参数：").append(definition.getRequired()).append("\n");
            }
        }
        String systemPrompt =
                "你是一个高速工具路由助手。你的任务是判断用户是否可以直接通过调用工具解决问题，并给出调用指令。\n" +
                        "请严格遵守以下规则，并只输出 JSON 格式结果。\n" +
                        "以下为支持使用的工具：\n" +
                        stringBuilder + "\n" +
                        "如果需要调用，请严格输出如下JSON格式，不要输出任何Markdown标记或废话：\n" +
                        "{\n" +
                        "  \"intent\": \"用户意图\",\n" +
                        "  \"toolCalls\": [\n" +
                        "    {\"toolName\": \"工具1\", \"toolArgs\": \"{\\\"参数\\\": \\\"值\\\"}\"},\n" +
                        "    {\"toolName\": \"工具2\", \"toolArgs\": \"{\\\"参数\\\": \\\"值\\\"}\"}\n" +
                        "  ]\n" +
                        "}\n" +
                        "如果没有需要调用的工具，toolCalls 请输出空数组 []。";

        // 2. 构造请求
        String routerModelName = request.getModel();
        LlmRequest.Message message = new LlmRequest.Message();
        message.setContent(systemPrompt);
        message.setRole("system");
        List<LlmRequest.Message> message1 = new ArrayList<>(List.of(message));
        message1.addAll(userQuery);
        LlmRequest routerRequest = LlmRequest.builder()
                .model(routerModelName)
                .messages(message1) //
                .temperature(0.7)
                .build();
        log.info("runRouterAnalysis 小模型判断是否使用工具请求参数：{}", JsonUtils.toJson(routerRequest));
        try {
            LlmResponse response = factory.getStrategy(vendor).chatWithTools(routerRequest, Collections.emptyList());

            String content = response.getMessage().getContent();
            log.debug("[Router] 原始响应: {}", content);

            // 清洗 Markdown (```json ... ```)
            String json = cleanJson(content);
            return objectMapper.readValue(json, RouterResult.class);

        } catch (Exception e) {
            log.warn("[Router] 解析失败: {}", e.getMessage());
            return null;
        }
    }

    /**
     * 直接执行工具 (利用现有的 ToolStrategyFactory)
     */
    private String executeToolDirectly(String toolName, String argsJsonStr) {
        try {
            ToolStrategy tool = toolFactory.getStrategy(toolName);
            if (tool == null) {
                return "错误：找不到名为 " + toolName + " 的工具实现。";
            }
            JsonNode argsNode = objectMapper.readTree(argsJsonStr);
            return tool.execute(argsNode);
        } catch (Exception e) {
            log.error("工具执行失败", e);
            return "工具执行异常: " + e.getMessage();
        }
    }

    /**
     * 构建总结 Prompt
     */
    private String buildSummaryPrompt(String originalQuery, String toolName, String toolResult) {
        return String.format(
                "\n\n用户的问题是：\"%s\"\n" +
                        "系统已自动调用工具【%s】获取了相关信息：\n" +
                        "```\n%s\n```\n" +
                        "请根据上述信息，以专业、亲切的口吻直接回答用户的问题。无需提及你是根据工具回答的。",
                originalQuery, toolName, toolResult
        );
    }

    private String buildMultiToolSummaryPrompt(String originalQuery, String combinedResults) {
        return String.format(
                "\n\n用户的问题是：\"%s\"\n" +
                        "系统已通过多个工具获取了以下信息：\n" +
                        "```\n%s\n```\n" +
                        "请结合以上所有信息，给用户一个全面、专业且亲切的回答。如果某些信息缺失，请礼貌说明。",
                originalQuery, combinedResults
        );
    }

    private String cleanJson(String content) {
        if (content == null || content.isEmpty()) return "{\"toolCalls\": []}";
        int start = content.indexOf("{");
        int end = content.lastIndexOf("}");
        if (start >= 0 && end > start) {
            return content.substring(start, end + 1);
        }
        return content;
    }

    /**
     * 流式输出对话
     * 改造为 void 返回，通过 SseEmitter 推送数据
     */
    public void chatStream(LlmVendor vendor, LlmRequest request, List<String> toolNames, SseEmitter emitter) {
        long startTotalTime = System.currentTimeMillis();

        // 0. 检查 Router 开关
        boolean enableRouter = routerConfig.isEnabled();

        String combinedToolOutput = "";

        // 1. === Router 阶段  ===
        if (enableRouter && toolNames != null && !toolNames.isEmpty()) {
            try {
                // 1.1 准备数据
                if (request.getMessages() == null || request.getMessages().isEmpty()) {
                    throw new LlmException("User input is empty");
                }
                String userInput = request.getMessages().get(request.getMessages().size() - 1).getContent();
                List<LlmRequest.Message> messagesForRouter = new ArrayList<>(request.getMessages());

                // 移除第一条消息 (保留 chatNew 的原有逻辑，可能是为了去掉 System Prompt 或者历史积压)
                if (request.getMessages().size() > 1) {
                    messagesForRouter.remove(0);
                }

                // 1.2 调用小模型判断意图
                // 通知客户端正在分析意图
//                sendSseEvent(emitter, "processing", "正在分析用户意图...");

                RouterResult routerResult = runRouterAnalysisCommon(vendor,request,messagesForRouter, toolNames);

                // 1.3 判断是否需要执行工具
                if (routerResult != null && routerResult.hasToolCalls()) {
                    log.info("🚀 [Stream-Router] 命中工具调用，数量: {}", routerResult.getToolCalls().size());

                    // 通知客户端正在执行工具
//                    sendSseEvent(emitter, "processing", "正在调用外部工具获取数据...");

                    // 1.4 并行执行工具
                    List<String> results = routerResult.getToolCalls().parallelStream().map(call -> {
                        String output = executeToolDirectly(call.getToolName(), call.getToolArgs());
                        return String.format("工具【%s】的结果：\n%s", call.getToolName(), output);
                    }).collect(java.util.stream.Collectors.toList());

                    combinedToolOutput = String.join("\n\n", results);
                    log.info("[Stream-Router] 工具执行完毕，结果长度: {}", combinedToolOutput.length());

                } else {
                    log.info("👻 [Stream-Router] 判断无需调用工具。");
                }

            } catch (Exception e) {
                log.error("[Stream-Router] 执行异常，降级回直接流式输出", e);
                // 异常不中断流，降级处理
            }
        }

        // 2. === 最终生成阶段 ===
        try {
            // 构造 Prompt
            String userInput = request.getMessages().get(request.getMessages().size() - 1).getContent();
            String newPrompt = buildMultiToolSummaryPrompt(userInput, combinedToolOutput);

            String originalContent = request.getMessages().get(0).getContent();
            request.getMessages().get(0).setContent(originalContent + "\n" + newPrompt);

            // 调用流式接口，传入空的 toolNames，防止模型再次发生工具调用（死循环）
            // 此时模型只负责根据上下文生成回答
            AgentStrategy implementation = factory.getStrategy(vendor);
            implementation.streamChat(request, Collections.emptyList(), emitter);
        } catch (Exception e) {
            log.error("流式生成异常", e);
            try {
                emitter.completeWithError(e);
            } catch (Exception ex) {
                // ignore
            }
        }
    }

    private void sendSseEvent(SseEmitter emitter, String eventName, String data) {
        try {
            emitter.send(SseEmitter.event().name(eventName).data(data));
        } catch (IOException e) {
            log.warn("发送 SSE 事件失败: {}", e.getMessage());
        }
    }
}