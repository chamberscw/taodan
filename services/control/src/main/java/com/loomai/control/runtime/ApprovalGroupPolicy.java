package com.loomai.control.runtime;

import java.util.Set;

/**
 * 会签/或签/比例会签的纯状态判定（不碰数据库，便于单测）。
 *
 * <ul>
 *   <li>{@code all} 会签：全部同意才通过；任一驳回即拒绝。</li>
 *   <li>{@code any} 或签：任一人同意即通过（其余待办取消）；全部驳回才拒绝。</li>
 *   <li>{@code ratio} 比例会签：同意人数达到 requiredApprovals 即通过；
 *       剩余待办即使全部同意也无法达标时拒绝。</li>
 * </ul>
 */
public final class ApprovalGroupPolicy {
    public static final String MODE_SINGLE = "single";
    public static final String MODE_ALL = "all";
    public static final String MODE_ANY = "any";
    public static final String MODE_RATIO = "ratio";
    public static final Set<String> MULTI_MODES = Set.of(MODE_ALL, MODE_ANY, MODE_RATIO);

    public enum Outcome { PENDING, APPROVED, REJECTED }

    private ApprovalGroupPolicy() {}

    public static boolean isMultiMode(String mode) {
        return mode != null && MULTI_MODES.contains(mode);
    }

    /**
     * 生效的通过所需人数：all=全部待办；any=1；ratio=配置的 requiredApprovals
     * （夹在 1..totalTasks 之间，避免审批人少于配置人数时永远无法通过）。
     */
    public static int requiredApprovals(String mode, Integer configured, int totalTasks) {
        int total = Math.max(1, totalTasks);
        if (MODE_ALL.equals(mode)) return total;
        if (MODE_ANY.equals(mode)) return 1;
        if (MODE_RATIO.equals(mode)) {
            int value = configured == null || configured < 1 ? 1 : configured;
            return Math.min(value, total);
        }
        return 1;
    }

    /** 一名审批人同意后的分组状态；remainingOpen 为本次同意后仍处于 open 的同组待办数。 */
    public static Outcome afterApprove(String mode, int requiredApprovals, int totalTasks, int approvedCount, int remainingOpen) {
        if (MODE_ANY.equals(mode)) return Outcome.APPROVED;
        if (MODE_ALL.equals(mode)) return approvedCount >= totalTasks ? Outcome.APPROVED : Outcome.PENDING;
        if (MODE_RATIO.equals(mode)) return approvedCount >= requiredApprovals ? Outcome.APPROVED : Outcome.PENDING;
        return Outcome.APPROVED;
    }

    /** 一名审批人驳回后的分组状态；remainingOpen 为本次驳回后仍处于 open 的同组待办数。 */
    public static Outcome afterReject(String mode, int requiredApprovals, int totalTasks,
                                      int approvedCount, int rejectedCount, int remainingOpen) {
        if (MODE_ALL.equals(mode)) return Outcome.REJECTED;
        if (MODE_ANY.equals(mode)) return remainingOpen == 0 ? Outcome.REJECTED : Outcome.PENDING;
        if (MODE_RATIO.equals(mode)) return approvedCount + remainingOpen < requiredApprovals ? Outcome.REJECTED : Outcome.PENDING;
        return Outcome.REJECTED;
    }
}
