package com.ticketing.identity.internal.application;

import com.ticketing.identity.internal.domain.User;
import com.ticketing.identity.internal.infra.UserRepository;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class UserProfileService {
  private final UserRepository users;

  public UserProfileService(UserRepository users) {
    this.users = users;
  }

  @Transactional(readOnly = true)
  public User get(UUID userId) {
    return users.findById(userId).orElseThrow(InvalidCredentialsException::new);
  }
}
