package org.example.service;

import com.alibaba.cloud.ai.dashscope.api.DashScopeApi;
import com.alibaba.cloud.ai.dashscope.chat.DashScopeChatModel;
import com.alibaba.cloud.ai.dashscope.chat.DashScopeChatOptions;
import com.alibaba.cloud.ai.graph.agent.ReactAgent;
import com.alibaba.cloud.ai.graph.exception.GraphRunnerException;
import org.example.agent.tool.DateTimeTools;
import org.example.agent.tool.InternalDocsTools;
import org.example.agent.tool.QueryLogsTools;
import org.example.agent.tool.QueryMetricsTools;
import org.example.agent.tool.UserProfileTools;
import org.example.config.KaiAgentProperties;
import org.example.context.AssembledPrompt;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.ai.tool.ToolCallbackProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 聊天服务
 * 封装 ReactAgent 对话的公共逻辑，包括模型创建、系统提示词构建、Agent 配置等
 */
@Service
public class ChatService {

    private static final Logger logger = LoggerFactory.getLogger(ChatService.class);

    @Autowired
    private InternalDocsTools internalDocsTools;

    @Autowired
    private DateTimeTools dateTimeTools;

    @Autowired
    private QueryMetricsTools queryMetricsTools;

    @Autowired(required = false)  // Mock 模式下才注册，所以设置为 optional,真实环境通过mcp配置注入
    private QueryLogsTools queryLogsTools;

    @Autowired
    private UserProfileTools userProfileTools;

    @Autowired
    private ToolCallbackProvider tools;

    @Autowired
    private ContextGovernanceService contextGovernanceService;

    @Autowired
    private KaiAgentProperties kaiAgentProperties;

    @Value("${spring.ai.dashscope.api-key}")
    private String dashScopeApiKey;

    @Value("${rag.model:qwen-plus}")
    private String chatModelName;

    /**
     * 创建 DashScope API 实例
     */
    public DashScopeApi createDashScopeApi() {
        return DashScopeApi.builder()
                .apiKey(dashScopeApiKey)
                .build();
    }

    /**
     * 创建 ChatModel
     * @param temperature 控制随机性 (0.0-1.0)
     * @param maxToken 最大输出长度
     * @param topP 核采样参数
     */
    public DashScopeChatModel createChatModel(DashScopeApi dashScopeApi, double temperature, int maxToken, double topP) {
        logger.info("当前使用模型: {}", chatModelName);
        return DashScopeChatModel.builder()
                .dashScopeApi(dashScopeApi)
                .defaultOptions(DashScopeChatOptions.builder()
                        .withModel(chatModelName)
                        .withTemperature(temperature)
                        .withMaxToken(maxToken)
                        .withTopP(topP)
                        .build())
                .build();
    }

    /**
     * 创建标准对话 ChatModel（默认参数）
     */
    public DashScopeChatModel createStandardChatModel(DashScopeApi dashScopeApi) {
        return createChatModel(dashScopeApi, 0.7, 2000, 0.9);
    }

    /**
     * 不包含会话历史与用户画像的基础系统说明（由上下文治理服务再组装与裁剪）。
     */
    public String buildBaseInstructions() {
        StringBuilder sb = new StringBuilder();
        sb.append("你是一个专业的智能助手，可以获取当前时间、搜索内部文档知识库，以及查询 Prometheus 告警信息。\n");
        sb.append("当用户询问时间相关问题时，使用 getCurrentDateTime 工具。\n");
        sb.append("当用户需要查询公司内部文档、流程、最佳实践或技术指南时，使用 queryInternalDocs 工具。\n");
        sb.append("用户上传的 Markdown/文本（简历、复盘、笔记等）会进入内部知识库；是否调用 queryInternalDocs 由你根据问题判断："
                + "与已上传资料或公司内部文档相关、需要事实依据时再检索；纯闲聊、与库无关的常识问题可不调用。"
                + "若用户明显在问「其本人已上传内容」且你需要引用具体段落，应使用 queryInternalDocs 后再答；"
                + "未检索时不要编造用户文档细节，也不要谎称系统无法存储用户文件（本系统支持上传与索引）。\n");
        sb.append("当用户需要查询 Prometheus 告警、监控指标或系统告警状态时，使用 queryPrometheusAlerts 工具。\n");
        sb.append("当用户需要查询腾讯云日志时，请调用腾讯云mcp服务查询,默认查询地域ap-guangzhou,查询时间范围为近一个月。\n");
        if (kaiAgentProperties.getUserProfile().isLlmWriteEnabled()) {
            sb.append("用户长期偏好持久化在 MySQL；若用户明确表达会持续有效的个人偏好（语气、详略、语言习惯、领域背景等），"
                    + "应调用 mergeUserProfile 工具并传入 JSON 对象合并写入；不要仅在自然语言回复中谎称已保存。"
                    + "偏好仅影响表达习惯，事实与引用仍须以 queryInternalDocs 等工具结果为准。\n");
        }
        sb.append('\n');
        return sb.toString();
    }

    /**
     * 构建完整系统提示词（画像 + 历史 + jtokkit token 预算裁剪），并写入 kai_context_metric（可配置关闭）。
     */
    public String buildSystemPrompt(List<Map<String, String>> history, String sessionId, String route) {
        return assembleSystemPrompt(history, sessionId, route).systemPrompt();
    }

    /**
     * 返回上下文治理后的完整信息（用于调试查看拼接与裁剪过程）。
     */
    public AssembledPrompt assembleSystemPrompt(List<Map<String, String>> history, String sessionId, String route) {
        return contextGovernanceService.assembleSystemPrompt(buildBaseInstructions(), history, sessionId, route);
    }

    /**
     * 动态构建方法工具数组
     * 根据 cls.mock-enabled 决定是否包含 QueryLogsTools
     */
    public Object[] buildMethodToolsArray() {
        List<Object> list = new ArrayList<>();
        list.add(dateTimeTools);
        list.add(internalDocsTools);
        list.add(queryMetricsTools);
        if (queryLogsTools != null) {
            list.add(queryLogsTools);
        }
        if (kaiAgentProperties.getUserProfile().isLlmWriteEnabled()) {
            list.add(userProfileTools);
        }
        return list.toArray();
    }

    /**
     * 获取工具回调列表，mcp服务提供的工具
     */
    public ToolCallback[] getToolCallbacks() {
        return tools.getToolCallbacks();
    }

    /**
     * 记录可用工具列表：mcp服务提供的工具
     */
    public void logAvailableTools() {
        ToolCallback[] toolCallbacks = tools.getToolCallbacks();
        logger.info("可用工具列表:");
        for (ToolCallback toolCallback : toolCallbacks) {
            logger.info(">>> {}", toolCallback.getToolDefinition().name());
        }
    }

    /**
     * 创建 ReactAgent
     * @param chatModel 聊天模型
     * @param systemPrompt 系统提示词
     * @return 配置好的 ReactAgent
     */
    public ReactAgent createReactAgent(DashScopeChatModel chatModel, String systemPrompt) {
        return ReactAgent.builder()
                .name("intelligent_assistant")
                .model(chatModel)
                .systemPrompt(systemPrompt)
                .methodTools(buildMethodToolsArray())
                .tools(getToolCallbacks())
                .build();
    }

    /**
     * 执行 ReactAgent 对话（非流式）
     * @param agent ReactAgent 实例
     * @param question 用户问题
     * @return AI 回复
     */
    public String executeChat(ReactAgent agent, String question) throws GraphRunnerException {
        logger.info("执行 ReactAgent.call() - 自动处理工具调用");
        var response = agent.call(question);
        String answer = response.getText();
        logger.info("ReactAgent 对话完成，答案长度: {}", answer.length());
        return answer;
    }
}
