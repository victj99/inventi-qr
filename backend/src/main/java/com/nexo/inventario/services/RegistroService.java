package com.nexo.inventario.services;

import com.nexo.inventario.domain.Activo;
import com.nexo.inventario.domain.Registro;
import com.nexo.inventario.repositories.RegistroRepository;
import io.jsonwebtoken.Claims;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

/**
 * Escrituras de registros (fallas y mantenimientos) en una sola transacción: registro, historial
 * del activo y estado operativo se confirman juntos o no se confirma ninguno.
 */
@Service
public class RegistroService {

    private final RegistroRepository registros;
    private final ActivoService activos;
    private final PushService push;

    public RegistroService(RegistroRepository registros, ActivoService activos, PushService push) {
        this.registros = registros;
        this.activos = activos;
        this.push = push;
    }

    @Transactional(readOnly = true)
    public Registro obtener(UUID id) {
        return registros
                .findById(id)
                .orElseThrow(
                        () -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Registro no encontrado"));
    }

    @Transactional
    public Registro crear(
            UUID activoId,
            String tipo,
            String descripcion,
            String tecnico,
            BigDecimal costo,
            LocalDate proxima,
            String evidenciaImagen,
            Claims autor) {
        if (!"falla".equals(tipo) && !"mantenimiento".equals(tipo)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Tipo inválido");
        }
        String evidencia = limpiarEvidencia(evidenciaImagen);
        Activo a = activos.obtener(activoId);

        Registro r = new Registro();
        r.id = UUID.randomUUID();
        r.activoId = activoId;
        r.tipo = tipo;
        r.estado = "abierta";
        r.fecha = Instant.now();
        r.descripcion = descripcion;
        r.tecnico = tecnico;
        r.costo = costo;
        r.proxima = proxima;
        r.evidenciaImagen = evidencia;
        registros.save(r);

        activos.entrada(activoId, autor, "Registro de " + tipo, "", r.descripcion);
        if ("falla".equals(tipo)) {
            activos.editar(activoId, Map.of("estadoOp", "averiado"), autor, "Falla reportada");
            String quien = autor != null ? autor.get("nombre", String.class) : "Usuario";
            String detalle = (descripcion == null || descripcion.isBlank())
                    ? "Reportada por " + quien
                    : descripcion.trim();
            push.notificarRoles(
                    List.of("administrador", "tecnico"),
                    "Nueva falla: " + a.codigo,
                    detalle,
                    "/#/activo/" + a.id,
                    "falla",
                    null);
        }
        return r;
    }

    @Transactional
    public Registro cerrar(UUID id, Claims autor) {
        Registro r = obtener(id);
        if (!"abierta".equals(r.estado)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "El registro ya está cerrado.");
        }
        r.estado = "cerrada";
        r.cerradaEn = Instant.now();
        registros.save(r);

        activos.entrada(r.activoId, autor, "Cierre de " + r.tipo, "abierta", "cerrada");
        Activo a = activos.obtener(r.activoId);
        if ("falla".equals(r.tipo) && "averiado".equals(a.estadoOp)) {
            activos.editar(r.activoId, Map.of("estadoOp", "operativo"), autor, "Falla resuelta");
        }
        if (a.responsable != null && !a.responsable.isBlank()) {
            push.notificarResponsable(
                    a.responsable,
                    ("falla".equals(r.tipo) ? "Falla resuelta: " : "Mantenimiento completado: ") + a.codigo,
                    "El equipo ya figura como " + a.estadoOp + ".",
                    "/#/activo/" + a.id,
                    r.tipo);
        }
        return r;
    }

    private static String limpiarEvidencia(String raw) {
        if (raw == null || raw.isBlank()) return null;
        String t = raw.trim();
        if (t.length() > 450_000) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST, "La imagen de evidencia supera el límite permitido.");
        }
        if (!t.startsWith("data:image/jpeg;base64,")
                && !t.startsWith("data:image/png;base64,")
                && !t.startsWith("data:image/webp;base64,")) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST, "Formato de evidencia no válido (usa JPEG, PNG o WebP).");
        }
        return t;
    }
}
