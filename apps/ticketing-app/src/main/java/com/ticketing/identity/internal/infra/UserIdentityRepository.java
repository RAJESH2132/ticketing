package com.ticketing.identity.internal.infra;

import com.ticketing.identity.internal.domain.Provider;
import com.ticketing.identity.internal.domain.UserIdentity;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface UserIdentityRepository extends JpaRepository<UserIdentity, UUID> {
  Optional<UserIdentity> findByProviderAndProviderSubject(
      Provider provider, String providerSubject);
}
