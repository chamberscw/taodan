package com.loomai.control.runtime;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

@RestController
public class RuntimeViewController {
    private static final Set<String> RESERVED_PARAMS = Set.of("page", "pageSize", "sort", "dir");
    private final RuntimeViewService service;

    public RuntimeViewController(RuntimeViewService service) {
        this.service = service;
    }

    /**
     * 「我的申请」 runtime view for the task center: rows are the caller's own
     * process instances projected onto the accepted ViewDef. Extra query
     * parameters whose names match a view filter id (e.g. {@code filter.type})
     * filter the rows; pageSize is capped at 10 by the service.
     */
    @GetMapping("/v1/projects/{projectId}/runtime-views/my-applications")
    public RuntimeViewService.MyApplicationsView myApplications(@PathVariable UUID projectId,
                                                                @RequestParam(required = false, defaultValue = "1") int page,
                                                                @RequestParam(required = false, defaultValue = "10") int pageSize,
                                                                @RequestParam(required = false) String sort,
                                                                @RequestParam(required = false) String dir,
                                                                HttpServletRequest request) {
        Map<String, String> params = new LinkedHashMap<>();
        request.getParameterMap().forEach((name, values) -> {
            if (RESERVED_PARAMS.contains(name) || values == null || values.length == 0) return;
            params.put(name, values[0]);
        });
        return service.myApplications(projectId, page, pageSize, sort, dir, params);
    }

    /**
     * 待办任务 tab: open tasks actionable by the caller, projected onto the accepted
     * todo / 待我审批 ViewDef (view designer list), paged at most 10 per page.
     */
    @GetMapping("/v1/projects/{projectId}/runtime-views/open-tasks")
    public RuntimeViewService.OpenTasksView openTasks(@PathVariable UUID projectId,
                                                      @RequestParam(required = false, defaultValue = "1") int page,
                                                      @RequestParam(required = false, defaultValue = "10") int pageSize,
                                                      @RequestParam(required = false) String sort,
                                                      @RequestParam(required = false) String dir,
                                                      HttpServletRequest request) {
        Map<String, String> params = new LinkedHashMap<>();
        request.getParameterMap().forEach((name, values) -> {
            if (RESERVED_PARAMS.contains(name) || values == null || values.length == 0) return;
            params.put(name, values[0]);
        });
        return service.openTasks(projectId, page, pageSize, sort, dir, params);
    }

    /** 我的已办：当前身份已办理（同意/驳回）的 runtime_task 行，投影到 .done ViewDef，分页上限 10。 */
    @GetMapping("/v1/projects/{projectId}/runtime-views/done-tasks")
    public RuntimeViewService.DoneTasksView doneTasks(@PathVariable UUID projectId,
                                                      @RequestParam(required = false, defaultValue = "1") int page,
                                                      @RequestParam(required = false, defaultValue = "10") int pageSize,
                                                      @RequestParam(required = false) String sort,
                                                      @RequestParam(required = false) String dir,
                                                      HttpServletRequest request) {
        Map<String, String> params = new LinkedHashMap<>();
        request.getParameterMap().forEach((name, values) -> {
            if (RESERVED_PARAMS.contains(name) || values == null || values.length == 0) return;
            params.put(name, values[0]);
        });
        return service.doneTasks(projectId, page, pageSize, sort, dir, params);
    }
}
