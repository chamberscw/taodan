package com.loomai.control.runtime;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class ApprovalGroupPolicyTest {
    @Test
    void requiredApprovalsDependsOnModeAndClampsToTotal() {
        assertThat(ApprovalGroupPolicy.requiredApprovals("all", null, 3)).isEqualTo(3);
        assertThat(ApprovalGroupPolicy.requiredApprovals("any", null, 3)).isEqualTo(1);
        assertThat(ApprovalGroupPolicy.requiredApprovals("ratio", 2, 3)).isEqualTo(2);
        assertThat(ApprovalGroupPolicy.requiredApprovals("ratio", 5, 3)).isEqualTo(3);
        assertThat(ApprovalGroupPolicy.requiredApprovals("ratio", null, 3)).isEqualTo(1);
        assertThat(ApprovalGroupPolicy.requiredApprovals("ratio", 0, 3)).isEqualTo(1);
    }

    @Test
    void allModeNeedsEveryApprovalAndRejectsOnFirstReject() {
        assertThat(ApprovalGroupPolicy.afterApprove("all", 3, 3, 2, 1)).isEqualTo(ApprovalGroupPolicy.Outcome.PENDING);
        assertThat(ApprovalGroupPolicy.afterApprove("all", 3, 3, 3, 0)).isEqualTo(ApprovalGroupPolicy.Outcome.APPROVED);
        assertThat(ApprovalGroupPolicy.afterReject("all", 3, 3, 1, 1, 1)).isEqualTo(ApprovalGroupPolicy.Outcome.REJECTED);
    }

    @Test
    void anyModeApprovesOnFirstApprovalAndRejectsOnlyWhenAllRejected() {
        assertThat(ApprovalGroupPolicy.afterApprove("any", 1, 3, 1, 2)).isEqualTo(ApprovalGroupPolicy.Outcome.APPROVED);
        assertThat(ApprovalGroupPolicy.afterReject("any", 1, 3, 0, 1, 2)).isEqualTo(ApprovalGroupPolicy.Outcome.PENDING);
        assertThat(ApprovalGroupPolicy.afterReject("any", 1, 3, 0, 2, 1)).isEqualTo(ApprovalGroupPolicy.Outcome.PENDING);
        assertThat(ApprovalGroupPolicy.afterReject("any", 1, 3, 0, 3, 0)).isEqualTo(ApprovalGroupPolicy.Outcome.REJECTED);
    }

    @Test
    void ratioModeApprovesAtThresholdAndRejectsWhenThresholdBecomesUnreachable() {
        assertThat(ApprovalGroupPolicy.afterApprove("ratio", 2, 3, 1, 2)).isEqualTo(ApprovalGroupPolicy.Outcome.PENDING);
        assertThat(ApprovalGroupPolicy.afterApprove("ratio", 2, 3, 2, 1)).isEqualTo(ApprovalGroupPolicy.Outcome.APPROVED);
        assertThat(ApprovalGroupPolicy.afterReject("ratio", 2, 3, 1, 1, 1)).isEqualTo(ApprovalGroupPolicy.Outcome.PENDING);
        assertThat(ApprovalGroupPolicy.afterReject("ratio", 2, 3, 0, 2, 1)).isEqualTo(ApprovalGroupPolicy.Outcome.REJECTED);
        assertThat(ApprovalGroupPolicy.afterReject("ratio", 2, 3, 1, 2, 0)).isEqualTo(ApprovalGroupPolicy.Outcome.REJECTED);
    }

    @Test
    void multiModeClassificationMatchesDesignerModes() {
        assertThat(ApprovalGroupPolicy.isMultiMode("single")).isFalse();
        assertThat(ApprovalGroupPolicy.isMultiMode("all")).isTrue();
        assertThat(ApprovalGroupPolicy.isMultiMode("any")).isTrue();
        assertThat(ApprovalGroupPolicy.isMultiMode("ratio")).isTrue();
        assertThat(ApprovalGroupPolicy.isMultiMode(null)).isFalse();
    }
}
