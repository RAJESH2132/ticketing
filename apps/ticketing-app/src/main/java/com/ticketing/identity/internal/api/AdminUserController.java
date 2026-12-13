package com.ticketing.identity.internal.api;

import com.ticketing.identity.internal.application.RoleAdminService;
import jakarta.validation.Valid;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/admin/users")
@PreAuthorize("hasRole('ADMIN')")
public class AdminUserController {
  private final RoleAdminService roleAdminService;

  public AdminUserController(RoleAdminService roleAdminService) {
    this.roleAdminService = roleAdminService;
  }

  @PostMapping("/{userId}/roles")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  void grantRole(@PathVariable UUID userId, @Valid @RequestBody GrantRoleRequest request) {
    roleAdminService.grant(userId, request.role());
  }
}
