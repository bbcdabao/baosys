package baosys.ai.api.module.contract;

import baosys.ai.api.module.payloads.ChatTurnRequest;
import baosys.ai.api.module.payloads.SubmitSecureSlotRequest;
import baosys.ai.api.module.payloads.SubmitWidgetInputRequest;
import baosys.ai.api.module.responses.ChatTurnResponse;
import baosys.ai.api.module.responses.ConversationDetailResponse;
import baosys.ai.api.module.responses.ConversationSummaryResponse;
import baosys.common.api.ApiResponse;
import jakarta.validation.Valid;
import java.util.List;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;

/**
 * 多轮智能对话与槽位引导工作流契约。
 */
public interface ChatApi {

    String PREFIX = "/v1/chat";

    @GetMapping("/sessions")
    ApiResponse<List<ConversationSummaryResponse>> listSessions(
        @RequestParam(name = "limit", defaultValue = "30") int limit
    );

    @GetMapping("/sessions/{sessionUuid}")
    ApiResponse<ConversationDetailResponse> getSession(@PathVariable("sessionUuid") String sessionUuid);

    @DeleteMapping("/sessions/{sessionUuid}")
    ApiResponse<Void> deleteSession(@PathVariable("sessionUuid") String sessionUuid);

    @PostMapping("/turns")
    ApiResponse<ChatTurnResponse> sendTurn(@Valid @RequestBody ChatTurnRequest request);

    @PostMapping("/turns/{sessionUuid}/secure-slot")
    ApiResponse<ChatTurnResponse> submitSecureSlot(
        @PathVariable("sessionUuid") String sessionUuid,
        @Valid @RequestBody SubmitSecureSlotRequest request
    );

    @PostMapping("/turns/{sessionUuid}/widget-input")
    ApiResponse<ChatTurnResponse> submitWidgetInput(
        @PathVariable("sessionUuid") String sessionUuid,
        @Valid @RequestBody SubmitWidgetInputRequest request
    );

    @PostMapping("/turns/{sessionUuid}/edit-slot/{slotKey}")
    ApiResponse<ChatTurnResponse> reopenSlotForEdit(
        @PathVariable("sessionUuid") String sessionUuid,
        @PathVariable("slotKey") String slotKey
    );

    @PostMapping("/turns/{sessionUuid}/confirm")
    ApiResponse<ChatTurnResponse> confirmExecution(@PathVariable("sessionUuid") String sessionUuid);

    @PostMapping("/turns/{sessionUuid}/cancel")
    ApiResponse<ChatTurnResponse> cancelWorkflow(@PathVariable("sessionUuid") String sessionUuid);
}
