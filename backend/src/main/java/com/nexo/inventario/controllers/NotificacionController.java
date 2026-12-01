package com.nexo.inventario.controllers;

import com.nexo.inventario.domain.Notificacion;
import com.nexo.inventario.security.PermisoInterceptor;
import com.nexo.inventario.security.RequirePermiso;
import com.nexo.inventario.services.PushService;
import io.jsonwebtoken.Claims;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api")
public class NotificacionController {

    private final PushService push;

    public NotificacionController(PushService push) {
        this.push = push;
    }

    public record KeysReq(
            @NotBlank(message = "obligatorio") String p256dh,
            @NotBlank(message = "obligatorio") String auth) {
    }

    public record SuscripcionReq(
            @NotBlank(message = "obligatorio") String endpoint,
            @NotNull(message = "obligatorio") @Valid KeysReq keys) {
    }

    @GetMapping("/push/clave-publica")
    @RequirePermiso("ver")
    public Map<String, Object> clavePublica() {
        return Map.of("publicKey", push.publicKey(), "habilitado", push.habilitado());
    }

    @PostMapping("/push/suscripciones")
    @RequirePermiso("ver")
    public Map<String, Object> suscribir(
            @Valid @RequestBody SuscripcionReq req, HttpServletRequest http) {
        var sub = push.suscribir(
                usuarioId(),
                req.endpoint(),
                req.keys().p256dh(),
                req.keys().auth(),
                http.getHeader("User-Agent"));
        return Map.of("ok", true, "id", sub.id);
    }

    @DeleteMapping("/push/suscripciones")
    @RequirePermiso("ver")
    public Map<String, Object> desuscribir(@RequestParam String endpoint) {
        push.desuscribir(usuarioId(), endpoint);
        return Map.of("ok", true);
    }

    @PostMapping("/push/prueba")
    @RequirePermiso("ver")
    public Map<String, Object> prueba() {
        int enviados = push.enviarPrueba(usuarioId());
        return Map.of("ok", true, "enviados", enviados);
    }

    @GetMapping("/notificaciones")
    @RequirePermiso("ver")
    public Map<String, Object> listar() {
        UUID uid = usuarioId();
        List<Notificacion> items = push.listar(uid);
        long noLeidas = push.contarNoLeidas(uid);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("items", items);
        out.put("noLeidas", noLeidas);
        return out;
    }

    @PostMapping("/notificaciones/{id}/leer")
    @RequirePermiso("ver")
    public Map<String, Object> marcarLeida(@PathVariable UUID id) {
        push.marcarLeida(usuarioId(), id);
        return Map.of("ok", true);
    }

    @PostMapping("/notificaciones/leer-todas")
    @RequirePermiso("ver")
    public Map<String, Object> marcarTodas() {
        push.marcarTodasLeidas(usuarioId());
        return Map.of("ok", true);
    }

    private static UUID usuarioId() {
        Claims c = PermisoInterceptor.claims();
        if (c == null || c.getSubject() == null) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "No autenticado");
        }
        try {
            return UUID.fromString(c.getSubject());
        } catch (IllegalArgumentException e) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "No autenticado");
        }
    }
}
