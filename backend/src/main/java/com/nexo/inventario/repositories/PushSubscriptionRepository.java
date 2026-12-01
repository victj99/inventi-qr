package com.nexo.inventario.repositories;

import com.nexo.inventario.domain.PushSubscription;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface PushSubscriptionRepository extends JpaRepository<PushSubscription, UUID> {
    List<PushSubscription> findByUsuarioId(UUID usuarioId);

    Optional<PushSubscription> findByEndpoint(String endpoint);

    void deleteByEndpointAndUsuarioId(String endpoint, UUID usuarioId);
}
