package com.example.media.api.web;

import com.example.media.api.transformation.RegisterTransformation;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.NullMarked;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * The admin's named-transformation endpoint, guarded by the {@link AdminKeyFilter}. It only maps
 * HTTP: the body becomes the use case's request and the registered transformation becomes the
 * response. Bad input is 400, an unexpected failure is 500.
 */
@RestController
@RequestMapping("/api/admin")
@RequiredArgsConstructor
@NullMarked
@Tag(name = "admin-transformation", description = "Named transformation registry (admin backend only).")
public class AdminTransformationController {
    private final RegisterTransformation registerTransformation;

    @Operation(
            summary = "Register a named transformation",
            description = "Defines or updates the transformation under name; the spec travels "
                    + "in the shared media JSON shape.",
            security = @SecurityRequirement(name = "adminKey"),
            responses = {
                    @ApiResponse(responseCode = "200", description = "The registered transformation at its current version.")
            })
    @PostMapping(path = "/transformation", consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<AdminTransformationResponse> register(@RequestBody AdminTransformationRequest body) {
        var registered = registerTransformation.register(body.name(), body.spec());
        return ResponseEntity.ok(new AdminTransformationResponse(registered.name(), registered.spec()));
    }
}
