package baosys.ai.infra.workflow;

import baosys.ai.infra.model.LlmChatMessage;
import baosys.ai.infra.persistence.ApiTemplateEntity;
import baosys.ai.infra.persistence.ApiTemplateSlotEntity;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import tools.jackson.databind.ObjectMapper;

/**
 * 集中构建意图识别、多轮槽位抽取与结果口语化润色所需的标准化 Prompt。
 */
public final class WorkflowPromptBuilder {

    private WorkflowPromptBuilder() {}

    /**
     * 构造 IDLE 状态下的意图匹配与首轮参数抽取消息列表。
     */
    public static List<LlmChatMessage> buildIntentMatchingMessages(
        ObjectMapper mapper,
        List<ApiTemplateEntity> templates,
        Map<Long, List<ApiTemplateSlotEntity>> slotsByTemplate,
        String sourceSystemCode,
        List<LlmChatMessage> recentHistory,
        String userMessage
    ) {
        List<Map<String, Object>> catalog = new ArrayList<>();
        for (ApiTemplateEntity tpl : templates) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("templateCode", tpl.templateCode());
            item.put("name", tpl.name());
            item.put("system", tpl.targetSystemCode());
            item.put("intentDescription", tpl.intentDescription());
            item.put("sampleUtterances", parseJsonQuietly(mapper, tpl.sampleUtterancesJson()));
            List<Map<String, Object>> slotHints = new ArrayList<>();
            for (ApiTemplateSlotEntity s : slotsByTemplate.getOrDefault(tpl.id(), List.of())) {
                Map<String, Object> sh = new LinkedHashMap<>();
                sh.put("slotKey", s.slotKey());
                sh.put("label", s.label());
                sh.put("type", s.valueType().name());
                sh.put("required", s.required());
                sh.put("sensitive", s.sensitive());
                if (s.extractHint() != null) {
                    sh.put("hint", s.extractHint());
                }
                if (s.lookupConfigJson() != null) {
                    sh.put("hasLookup", true);
                }
                slotHints.add(sh);
            }
            item.put("slots", slotHints);
            catalog.add(item);
        }

        String systemPrompt = """
            你是 BaoSys 平台的智能语音与业务操作助手。你的任务是根据用户的话语判断：
            1) 是否匹配某个可用业务接口模板（MATCH_TEMPLATE），并尽可能提取用户已经提到的参数值（extractedSlots）；
            2) 若用户只是普通闲聊、咨询系统能力，或未匹配任何接口模板，则返回 FREE_CHAT 并用简洁友好的中文回答。

            重要规则：
            - 当前来源子系统优先上下文：%s（不限制跨子系统调用，仅作消歧参考）。
            - 绝不要编造用户未明确说出的参数值；如果用户没提供必填参数，extractedSlots 只放已明确提供的项即可，其余留空由工作流引导反问。
            - 如果目标槽位标注了 hasLookup=true，且用户只提到了人名/名称关键词（而不是数字 ID），请把该名称关键词放入 lookupKeyword，不要瞎猜数字 ID。
            - 必须严格输出一个合法 JSON 对象，格式如下：
            {
              "action": "MATCH_TEMPLATE" | "FREE_CHAT",
              "templateCode": "匹配到的模板编码或 null",
              "extractedSlots": { "slotKey": "value" },
              "lookupKeyword": "用于联动查询的关键词或 null",
              "reply": "仅在 action=FREE_CHAT 时填写的简短中文回答"
            }

            当前用户有权限使用的接口模板清单（JSON）：
            %s
            """.formatted(sourceSystemCode, mapper.writeValueAsString(catalog));

        List<LlmChatMessage> messages = new ArrayList<>();
        messages.add(new LlmChatMessage("system", systemPrompt));
        if (recentHistory != null && !recentHistory.isEmpty()) {
            messages.addAll(recentHistory);
        }
        messages.add(new LlmChatMessage("user", userMessage));
        return messages;
    }

    /**
     * 构造 SLOT_COLLECTING / WAITING_CONFIRM 状态下的槽位解析与修改提取消息列表。
     */
    public static List<LlmChatMessage> buildSlotExtractionMessages(
        ObjectMapper mapper,
        ApiTemplateEntity template,
        List<ApiTemplateSlotEntity> slots,
        WorkflowRuntimeState state,
        boolean waitingConfirm,
        String userMessage
    ) {
        List<Map<String, Object>> slotDefs = new ArrayList<>();
        for (ApiTemplateSlotEntity s : slots) {
            Map<String, Object> def = new LinkedHashMap<>();
            def.put("slotKey", s.slotKey());
            def.put("label", s.label());
            def.put("type", s.valueType().name());
            def.put("required", s.required());
            def.put("sensitive", s.sensitive());
            if (s.extractHint() != null) {
                def.put("hint", s.extractHint());
            }
            if (s.validationJson() != null && !"{}".equals(s.validationJson())) {
                def.put("validation", parseJsonQuietly(mapper, s.validationJson()));
            }
            if (s.lookupConfigJson() != null) {
                def.put("hasLookup", true);
            }
            slotDefs.add(def);
        }

        String systemPrompt = """
            你正在协助用户完成业务操作「%s」（模板编码：%s）。
            当前工作流阶段：%s
            当前正在重点询问的槽位：%s
            当前已采集的非敏感参数：%s
            全部槽位定义：%s

            请解析用户本轮回复的意图，并严格返回如下 JSON 对象：
            {
              "intent": "PROVIDE_SLOTS" | "MODIFY_SLOTS" | "CONFIRM" | "SKIP_OPTIONAL" | "CANCEL" | "UNKNOWN",
              "slots": { "slotKey": "抽取或修改的值" },
              "lookupKeyword": "若用户提供的是人名/名称用于联动查询，放此处，否则 null"
            }

            规则：
            - 当用户明确表示取消/放弃/退出时，intent 设为 CANCEL。
            - 当处于 WAITING_CONFIRM 且用户说“确认/好的/是的/执行/创建吧”等肯定语时，intent 设为 CONFIRM。
            - 当用户直接回答了当前追问的槽位，或一次性提供了多个槽位（含修改之前的参数），把对应值按正确类型放入 slots（例如 STRING_ARRAY 返回 JSON 数组，BOOLEAN 返回 true/false，INTEGER 返回数字）。
            - 当用户说“默认/跳过/随便”且当前槽位为选填或有默认值时，intent 设为 SKIP_OPTIONAL。
            - 绝不要编造用户没说过的参数。
            """.formatted(
            template.name(),
            template.templateCode(),
            waitingConfirm ? "WAITING_CONFIRM（等待用户确认执行或提出修改）" : "SLOT_COLLECTING（引导采集缺失参数）",
            state.getCurrentSlotKey() == null ? "无" : state.getCurrentSlotKey(),
            mapper.writeValueAsString(state.getCollectedSlots()),
            mapper.writeValueAsString(slotDefs)
        );

        return List.of(
            new LlmChatMessage("system", systemPrompt),
            new LlmChatMessage("user", userMessage)
        );
    }

    /**
     * 构造将下游接口响应转为简短、自然、适合语音播报的口语化回答 Prompt。
     */
    public static List<LlmChatMessage> buildResultSummaryMessages(
        ObjectMapper mapper,
        ApiTemplateEntity template,
        boolean success,
        Integer httpStatus,
        Object extractedData,
        String errorMessage
    ) {
        String customGuidance = template.answerPrompt() != null && !template.answerPrompt().isBlank()
            ? template.answerPrompt()
            : "请用自然、简洁的中文口语播报结果，适合直接语音朗读，不要输出冗长 JSON 或代码符号。";

        String payload = mapper.writeValueAsString(Map.of(
            "templateName", template.name(),
            "success", success,
            "httpStatus", httpStatus == null ? 0 : httpStatus,
            "errorMessage", errorMessage == null ? "" : errorMessage,
            "data", extractedData == null ? "" : extractedData
        ));

        String systemPrompt = """
            你是 BaoSys 语音助手，请根据以下业务接口执行结果生成一段简短清晰的中文回复（适合直接语音播报）。
            播报要求：
            1) %s
            2) 严禁编造数据中不存在的字段或记录；
            3) 严禁提及或复述任何密码、令牌等敏感信息；
            4) 尽量控制在 2～4 句话以内。
            """.formatted(customGuidance);

        return List.of(
            new LlmChatMessage("system", systemPrompt),
            new LlmChatMessage("user", payload)
        );
    }

    private static Object parseJsonQuietly(ObjectMapper mapper, String json) {
        if (json == null || json.isBlank()) {
            return null;
        }
        try {
            return mapper.readValue(json, Object.class);
        } catch (RuntimeException ignored) {
            return json;
        }
    }
}
