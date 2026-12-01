package com.nexo.inventario.repositories;

import com.nexo.inventario.domain.Area;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface AreaRepository extends JpaRepository<Area, UUID> {
    Optional<Area> findByNombreIgnoreCase(String nombre);

    List<Area> findAllByOrderByNombreAsc();
}
