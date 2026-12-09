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

  /** What login and refresh hand back to the controller. */
  public record IssuedTokens(String accessToken, String refreshToken) {}

  private final UserRepository users;
  private final PasswordEncoder passwordEncoder;
  private final TokenService tokenService;
  private final String dummyHash;
  private final RefreshTokenService refreshTokens;

  public LoginService(
      UserRepository users,
      PasswordEncoder passwordEncoder,
      TokenService tokenService,
      RefreshTokenService refreshTokens) {
    this.users = users;
    this.passwordEncoder = passwordEncoder;
    this.tokenService = tokenService;
    this.dummyHash = passwordEncoder.encode("dummy-password-for-equal-timing");
    this.refreshTokens = refreshTokens;
  }

  @Transactional
  public IssuedTokens login(String email, String password, String ip, String userAgent) {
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
    String access = tokenService.issueAccessToken(user);
    String refresh = refreshTokens.issueForNewLogin(user.getId(), ip, userAgent);
    return new IssuedTokens(access, refresh);
  }

  public void logout(String rawRefreshToken) {
    refreshTokens.revokeFamilyOf(rawRefreshToken);
  }

  /** NOT @Transactional on purpose: we'll see why when the tests fail. */
  public IssuedTokens refresh(String rawRefreshToken, String ip, String userAgent) {
    RefreshTokenService.Rotation rotation = refreshTokens.rotate(rawRefreshToken, ip, userAgent);
    User user =
        users
            .findById(rotation.userId())
            .filter(u -> u.getStatus() == UserStatus.ACTIVE)
            .orElseThrow(InvalidRefreshTokenException::new);
    return new IssuedTokens(tokenService.issueAccessToken(user), rotation.refreshToken());
  }
}
