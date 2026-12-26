package com.loomai.control.modelgateway;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class ModelGatewayController {
    private final ModelGatewayService service;

    @GetMapping("/v1/model-gateway/policy")
    public ModelGatewayPolicy policy() { return service.policy(); }

    @PutMapping("/v1/model-gateway/policy")
    public ModelGatewayPolicy updatePolicy(@RequestBody ModelGatewayPolicy policy) { return service.updatePolicy(policy); }

    @PostMapping("/v1/model-gateway/preview")
    public ModelGatewayService.InvocationPreview preview(@RequestBody ModelGatewayService.InvocationRequest request) {
        return service.preview(request);
    }

    @PostMapping("/v1/model-gateway/invoke")
    public ModelGatewayInvocationService.CompletionResult invoke(@RequestBody ModelGatewayInvocationService.CompletionRequest request) {
        return invocations.complete(request);
    }

    private final ModelGatewayInvocationService invocations;
    public ModelGatewayController(ModelGatewayService service, ModelGatewayInvocationService invocations) {
        this.service = service; this.invocations = invocations;
    }
}
