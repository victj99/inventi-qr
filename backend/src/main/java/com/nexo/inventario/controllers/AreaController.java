package com.nexo.inventario.controllers;

import com.nexo.inventario.domain.Activo;
import com.nexo.inventario.domain.Area;
import com.nexo.inventario.repositories.ActivoRepository;
import com.nexo.inventario.security.RequirePermiso;
import com.nexo.inventario.services.AreaService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/areas")
public class AreaController {

    private final AreaService service;
    private final ActivoRepository activos;

    public AreaController(AreaService service, ActivoRepository activos) {
        this.service = service;
        this.activos = activos;
    }

    public record CrearAreaReq(
            @NotBlank(message = "obligatorio") @Size(max = 120, message = "máximo 120 caracteres")
                    String nombre,
            @Size(max = 250, message = "máximo 250 caracteres") String descripcion,
            @Size(max = 120, message = "máximo 120 caracteres") String responsableSugerido) {
    }

    public record EditarAreaReq(
            @Size(max = 120, message = "máximo 120 caracteres") String nombre,
            @Size(max = 250, message = "máximo 250 caracteres") String descripcion,
            @Size(max = 120, message = "máximo 120 caracteres") String responsableSugerido,
            Boolean activa) {
    }

    @GetMapping
    @RequirePermiso("ver")
    public List<Map<String, Object>> listar() {
        Map<String, Long> conteo = new HashMap<>();
        for (Activo a : activos.findAll()) {
            if (!"de baja".equals(a.estadoOp) && a.ubicacion != null) {
                conteo.merge(a.ubicacion, 1L, Long::sum);
            }
        }
        return service.listar().stream().map(a -> vista(a, conteo.getOrDefault(a.nombre, 0L))).toList();
    }

    @PostMapping
    @RequirePermiso("areas")
    public Map<String, Object> crear(@Valid @RequestBody CrearAreaReq req) {
        Area area = service.crear(req.nombre(), req.descripcion(), req.responsableSugerido());
        return vista(area, 0L);
    }

    @PatchMapping("/{id}")
    @RequirePermiso("areas")
    public Map<String, Object> editar(@PathVariable UUID id, @Valid @RequestBody EditarAreaReq req) {
        Area area = service.editar(id, req.nombre(), req.descripcion(), req.responsableSugerido(), req.activa());
        long count = activos.findByUbicacion(area.nombre).stream()
                .filter(a -> !"de baja".equals(a.estadoOp))
                .count();
        return vista(area, count);
    }

    private static Map<String, Object> vista(Area a, long activosCount) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", a.id);
        m.put("nombre", a.nombre);
        m.put("descripcion", a.descripcion);
        m.put("responsableSugerido", a.responsableSugerido);
        m.put("activa", a.activa);
        m.put("activos", activosCount);
        m.put("creadoEn", a.creadoEn);
        return m;
    }
}
