package com.ticketing.identity.internal.infra;

import com.ticketing.identity.internal.domain.UserRole;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface UserRoleRepository extends JpaRepository<UserRole, UserRole.Id> {
  List<UserRole> findByIdUserId(UUID userId);
}
