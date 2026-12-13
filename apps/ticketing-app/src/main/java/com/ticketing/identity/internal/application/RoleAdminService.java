package com.ticketing.identity.internal.application;

import com.ticketing.identity.internal.domain.Role;
import com.ticketing.identity.internal.domain.UserRole;
import com.ticketing.identity.internal.infra.UserRepository;
import com.ticketing.identity.internal.infra.UserRoleRepository;
import java.time.Clock;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class RoleAdminService {
  private final UserRepository users;
  private final UserRoleRepository userRoles;
  private final Clock clock;

  public RoleAdminService(UserRepository users, UserRoleRepository userRoles, Clock clock) {
    this.users = users;
    this.userRoles = userRoles;
    this.clock = clock;
  }

  @Transactional
  public void grant(UUID userId, Role role) {
    if (!users.existsById(userId)) {
      throw new UserNotFoundException();
    }
    if (!userRoles.existsById(new UserRole.Id(userId, role))) {
      userRoles.save(UserRole.grant(userId, role, clock));
    }
  }
}
