package com.ticketing.identity.internal.application;

import com.ticketing.identity.internal.domain.User;
import com.ticketing.identity.internal.domain.UserStatus;
import com.ticketing.identity.internal.infra.UserRepository;
import java.util.Optional;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class LoginService {
  private final UserRepository users;
  private final PasswordEncoder passwordEncoder;
  private final TokenService tokenService;
  private final String dummyHash;

  public LoginService(
      UserRepository users, PasswordEncoder passwordEncoder, TokenService tokenService) {
    this.users = users;
    this.passwordEncoder = passwordEncoder;
    this.tokenService = tokenService;
    this.dummyHash = passwordEncoder.encode("dummy-password-for-equal-timing");
  }

  @Transactional(readOnly = true)
  public String login(String email, String password) {
    Optional<User> found = users.findByEmailIgnoreCase(email);
    if (found.isEmpty()) {
      passwordEncoder.matches(password, dummyHash);
      throw new InvalidCredentialsException();
    }
    User user = found.get();
    if (user.getPasswordHash() == null // social-only account (P1-T2)
        || !passwordEncoder.matches(password, user.getPasswordHash())
        || user.getStatus() != UserStatus.ACTIVE) {
      throw new InvalidCredentialsException();
    }
    return tokenService.issueAccessToken(user);
  }
}
