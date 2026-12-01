package com.nexo.inventario.repositories;

import com.nexo.inventario.domain.EventoUsuario;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface EventoUsuarioRepository extends JpaRepository<EventoUsuario, UUID> {
    List<EventoUsuario> findTop100ByOrderByFechaDesc();
}
