package com.loomai.control.validation;

import com.loomai.control.change.ChangeSetDetail;
import com.loomai.control.change.ChangeSetService;
import com.loomai.control.common.ApiException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** Deterministic, bounded validation repair. The first tool fixes P0 test-coverage gaps by generating TestCases. */
@Service
public class AutoFixService {
    public record AppliedFix(String kind, int count, List<String> caseKinds) {}
    public record AutoFixResult(UUID changeSetId, String beforeStatus, String afterStatus, List<AppliedFix> appliedFixes,
                                List<String> remainingBlockers) {}

    private final ChangeSetService changeSets;
    private final TestCaseGenerationService testCases;
    public AutoFixService(ChangeSetService changeSets, TestCaseGenerationService testCases) {
        this.changeSets = changeSets; this.testCases = testCases;
    }

    @Transactional
    public AutoFixResult autoFix(UUID changeSetId) {
        ChangeSetDetail before = changeSets.get(changeSetId);
        if (!Set.of("open", "in_review").contains(before.status()))
            throw ApiException.conflict("INVALID_STATE", "Only open / in_review ChangeSets can be auto-fixed", Map.of("status", before.status()));
        ChangeSetDetail validated = changeSets.validate(changeSetId);
        List<ChangeSetDetail.Finding> findings = validated.latestValidation() == null ? List.of() : validated.latestValidation().findings();
        boolean missingCoverage = findings.stream().anyMatch(f -> "TEST_P0_COVERAGE_MISSING".equals(f.code()) || "TEST_CASES_MISSING".equals(f.code()));
        List<AppliedFix> applied = new ArrayList<>();
        ChangeSetDetail after = validated;
        if (missingCoverage) {
            TestCaseGenerationService.GenerationResult generated = testCases.generate(validated.projectId(), null);
            applied.add(new AppliedFix("generate_test_cases", generated.cases().size(), generated.cases().stream().map(TestCaseGenerationService.GeneratedCase::testKind).toList()));
            after = changeSets.validate(changeSetId);
        }
        List<String> blockers = after.latestValidation() == null ? List.of() : after.latestValidation().findings().stream()
                .filter(f -> "blocker".equals(f.severity()) || "error".equals(f.severity())).map(ChangeSetDetail.Finding::code).distinct().toList();
        return new AutoFixResult(changeSetId, validated.latestValidation().status(), after.latestValidation().status(), applied, blockers);
    }
}
