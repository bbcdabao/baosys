package baosys.ai.infra.workflow;

import baosys.ai.api.module.responses.LookupCandidate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 持久化到 {@code ai_conversation.workflow_state_json} 的工作流状态快照。
 *
 * <p>安全红线：{@code collectedSlots} 仅保存非敏感槽位值；敏感槽位仅在 {@code sensitiveFilledKeys}
 * 中记录是否已录入，明文仅存于 {@link SensitiveSlotVault}。</p>
 */
public class WorkflowRuntimeState {

    private Map<String, Object> collectedSlots = new LinkedHashMap<>();
    private Set<String> sensitiveFilledKeys = new LinkedHashSet<>();
    private String currentSlotKey;
    private List<LookupCandidate> lookupCandidates = new ArrayList<>();
    private String pendingConfirmPrompt;

    public static WorkflowRuntimeState empty() {
        return new WorkflowRuntimeState();
    }

    public Map<String, Object> getCollectedSlots() {
        return collectedSlots;
    }

    public void setCollectedSlots(Map<String, Object> collectedSlots) {
        this.collectedSlots = collectedSlots == null ? new LinkedHashMap<>() : new LinkedHashMap<>(collectedSlots);
    }

    public Set<String> getSensitiveFilledKeys() {
        return sensitiveFilledKeys;
    }

    public void setSensitiveFilledKeys(Set<String> sensitiveFilledKeys) {
        this.sensitiveFilledKeys = sensitiveFilledKeys == null
            ? new LinkedHashSet<>()
            : new LinkedHashSet<>(sensitiveFilledKeys);
    }

    public String getCurrentSlotKey() {
        return currentSlotKey;
    }

    public void setCurrentSlotKey(String currentSlotKey) {
        this.currentSlotKey = currentSlotKey;
    }

    public List<LookupCandidate> getLookupCandidates() {
        return lookupCandidates;
    }

    public void setLookupCandidates(List<LookupCandidate> lookupCandidates) {
        this.lookupCandidates = lookupCandidates == null
            ? new ArrayList<>()
            : new ArrayList<>(lookupCandidates);
    }

    public String getPendingConfirmPrompt() {
        return pendingConfirmPrompt;
    }

    public void setPendingConfirmPrompt(String pendingConfirmPrompt) {
        this.pendingConfirmPrompt = pendingConfirmPrompt;
    }
}
