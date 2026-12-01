package com.nexo.inventario.repositories;

import com.nexo.inventario.domain.Notificacion;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface NotificacionRepository extends JpaRepository<Notificacion, UUID> {
    List<Notificacion> findTop30ByUsuarioIdOrderByCreadoEnDesc(UUID usuarioId);

    long countByUsuarioIdAndLeidaFalse(UUID usuarioId);

    boolean existsByUsuarioIdAndDedupKey(UUID usuarioId, String dedupKey);

    List<Notificacion> findByUsuarioIdAndLeidaFalse(UUID usuarioId);
}
