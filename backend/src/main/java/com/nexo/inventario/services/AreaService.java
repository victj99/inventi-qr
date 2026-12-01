package com.nexo.inventario.services;

import com.nexo.inventario.domain.Activo;
import com.nexo.inventario.domain.Area;
import com.nexo.inventario.repositories.ActivoRepository;
import com.nexo.inventario.repositories.AreaRepository;
import java.util.List;
import java.util.UUID;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
public class AreaService implements ApplicationRunner {

    private final AreaRepository areas;
    private final ActivoRepository activos;

    public AreaService(AreaRepository areas, ActivoRepository activos) {
        this.areas = areas;
        this.activos = activos;
    }

    @Override
    @Transactional
    public void run(ApplicationArguments args) {
        sincronizarDesdeActivos();
    }

    @Transactional
    public void sincronizarDesdeActivos() {
        for (Activo a : activos.findAll()) {
            asegurarArea(a.ubicacion);
        }
    }

    @Transactional
    public void asegurarArea(String nombre) {
        String limpio = nombre == null ? "" : nombre.trim();
        if (limpio.isEmpty()) return;
        if (areas.findByNombreIgnoreCase(limpio).isEmpty()) {
            Area area = new Area();
            area.nombre = limpio;
            areas.save(area);
        }
    }

    @Transactional(readOnly = true)
    public List<Area> listar() {
        return areas.findAllByOrderByNombreAsc();
    }

    @Transactional
    public Area crear(String nombre, String descripcion, String responsableSugerido) {
        String limpio = validarNombre(nombre);
        if (areas.findByNombreIgnoreCase(limpio).isPresent()) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT, "Ya existe un área con el nombre " + limpio);
        }
        Area area = new Area();
        area.nombre = limpio;
        area.descripcion = limpiar(descripcion, 250);
        area.responsableSugerido = limpiar(responsableSugerido, 120);
        area.activa = true;
        return areas.save(area);
    }

    @Transactional
    public Area editar(
            UUID id, String nombre, String descripcion, String responsableSugerido, Boolean activa) {
        Area area = areas.findById(id)
                .orElseThrow(
                        () -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Área no encontrada"));
        String anterior = area.nombre;
        if (nombre != null) {
            String limpio = validarNombre(nombre);
            areas.findByNombreIgnoreCase(limpio)
                    .filter(x -> !x.id.equals(id))
                    .ifPresent(x -> {
                        throw new ResponseStatusException(
                                HttpStatus.CONFLICT, "Ya existe un área con el nombre " + limpio);
                    });
            if (!limpio.equals(anterior)) {
                List<Activo> afectados = activos.findByUbicacion(anterior);
                afectados.forEach(a -> a.ubicacion = limpio);
                activos.saveAll(afectados);
                area.nombre = limpio;
            }
        }
        if (descripcion != null) area.descripcion = limpiar(descripcion, 250);
        if (responsableSugerido != null)
            area.responsableSugerido = limpiar(responsableSugerido, 120);
        if (activa != null) area.activa = activa;
        return areas.save(area);
    }

    private static String validarNombre(String nombre) {
        String limpio = nombre == null ? "" : nombre.trim();
        if (limpio.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "El nombre del área es obligatorio");
        }
        if (limpio.length() > 120) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Máximo 120 caracteres");
        }
        return limpio;
    }

    private static String limpiar(String valor, int max) {
        if (valor == null) return "";
        String t = valor.trim();
        return t.length() <= max ? t : t.substring(0, max);
    }
}
