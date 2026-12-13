package com.ticketing.identity.internal.application;

import com.ticketing.identity.internal.domain.Role;
import com.ticketing.identity.internal.domain.User;
import com.ticketing.identity.internal.domain.UserRole;
import com.ticketing.identity.internal.infra.UserRepository;
import com.ticketing.identity.internal.infra.UserRoleRepository;
import java.time.Clock;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class RegistrationService {
  private final UserRepository users;
  private final UserRoleRepository userRoles;
  private final PasswordEncoder passwordEncoder;
  private final Clock clock;

  RegistrationService(
      UserRepository users,
      UserRoleRepository userRoles,
      PasswordEncoder passwordEncoder,
      Clock clock) {
    this.users = users;
    this.userRoles = userRoles;
    this.passwordEncoder = passwordEncoder;
    this.clock = clock;
  }

  @Transactional
  public User register(String email, String rawPassword, String displayName) {
    if (users.existsByEmailIgnoreCase(email)) {
      throw new EmailAlreadyRegisteredException();
    }
    String hash = passwordEncoder.encode(rawPassword);
    User user = User.register(email, hash, displayName, clock);
    User saved;
    try {
      saved = users.saveAndFlush(user);
    } catch (DataIntegrityViolationException e) {
      throw new EmailAlreadyRegisteredException();
    }
    userRoles.save(UserRole.grant(saved.getId(), Role.USER, clock));
    return saved;
  }
}
