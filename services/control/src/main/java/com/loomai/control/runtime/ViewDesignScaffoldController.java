package com.loomai.control.runtime;

import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

@RestController
public class ViewDesignScaffoldController {
    private final DoneViewScaffoldService scaffoldService;

    public ViewDesignScaffoldController(DoneViewScaffoldService scaffoldService) {
        this.scaffoldService = scaffoldService;
    }

    /** 幂等初始化项目的「我的已办」.done 视图工件；需要 artifact.edit 权限，后续修改走 ChangeSet H2 审核。 */
    @PostMapping("/v1/projects/{projectId}/view-designer/done-view")
    public DoneViewScaffoldService.DoneViewScaffold ensureDoneView(@PathVariable UUID projectId) {
        return scaffoldService.ensureDoneView(projectId);
    }
}
