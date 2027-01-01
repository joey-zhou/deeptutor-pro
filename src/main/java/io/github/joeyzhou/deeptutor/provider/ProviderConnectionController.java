package io.github.joeyzhou.deeptutor.provider;

import io.github.joeyzhou.deeptutor.academic.AcademicAccessGuard;
import io.github.joeyzhou.deeptutor.academic.AuthUser;
import io.github.joeyzhou.deeptutor.common.ApiResponse;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/providers")
public class ProviderConnectionController {

    private final AcademicAccessGuard accessGuard;
    private final ProviderConnectionService providerService;

    public ProviderConnectionController(
            AcademicAccessGuard accessGuard,
            ProviderConnectionService providerService) {
        this.accessGuard = accessGuard;
        this.providerService = providerService;
    }

    @GetMapping("/presets")
    public ApiResponse<List<ProviderPresets.ProviderPreset>> presets() {
        return ApiResponse.ok(providerService.listPresets());
    }

    @GetMapping
    public ApiResponse<List<ProviderConnectionService.ProviderConnectionView>> list() {
        AuthUser actor = accessGuard.currentUser();
        return ApiResponse.ok(providerService.listConnections(actor));
    }

    @PostMapping
    public ApiResponse<ProviderConnectionService.ProviderConnectionView> create(
            @RequestBody ProviderConnectionService.CreateProviderRequest request) {
        AuthUser actor = accessGuard.currentUser();
        return ApiResponse.ok(providerService.createConnection(actor, request));
    }

    @PutMapping("/{id}")
    public ApiResponse<ProviderConnectionService.ProviderConnectionView> update(
            @PathVariable("id") Long id,
            @RequestBody ProviderConnectionService.UpdateProviderRequest request) {
        AuthUser actor = accessGuard.currentUser();
        return ApiResponse.ok(providerService.updateConnection(actor, id, request));
    }

    @PostMapping("/{id}/default")
    public ApiResponse<ProviderConnectionService.ProviderConnectionView> setDefault(@PathVariable("id") Long id) {
        AuthUser actor = accessGuard.currentUser();
        return ApiResponse.ok(providerService.setDefault(actor, id));
    }

    @PostMapping("/{id}/check")
    public ApiResponse<ProviderConnectionService.ConnectivityCheckResult> check(@PathVariable("id") Long id) {
        AuthUser actor = accessGuard.currentUser();
        return ApiResponse.ok(providerService.checkConnectivity(actor, id));
    }

    @DeleteMapping("/{id}")
    public ApiResponse<Void> delete(@PathVariable("id") Long id) {
        AuthUser actor = accessGuard.currentUser();
        providerService.deleteConnection(actor, id);
        return ApiResponse.ok(null);
    }
}
