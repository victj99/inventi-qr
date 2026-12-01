package com.nexo.inventario.services;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.nexo.inventario.domain.Activo;
import com.nexo.inventario.domain.Notificacion;
import com.nexo.inventario.domain.PushSubscription;
import com.nexo.inventario.domain.Registro;
import com.nexo.inventario.domain.Usuario;
import com.nexo.inventario.repositories.ActivoRepository;
import com.nexo.inventario.repositories.NotificacionRepository;
import com.nexo.inventario.repositories.PushSubscriptionRepository;
import com.nexo.inventario.repositories.RegistroRepository;
import com.nexo.inventario.repositories.UsuarioRepository;
import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.Security;
import java.time.LocalDate;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import nl.martijndwars.webpush.Encoding;
import nl.martijndwars.webpush.Notification;
import nl.martijndwars.webpush.Utils;
import org.apache.http.HttpResponse;
import org.apache.http.util.EntityUtils;
import org.bouncycastle.jce.ECNamedCurveTable;
import org.bouncycastle.jce.interfaces.ECPrivateKey;
import org.bouncycastle.jce.interfaces.ECPublicKey;
import org.bouncycastle.jce.provider.BouncyCastleProvider;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.scheduling.annotation.Async;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
public class PushService {

    private static final Logger log = LoggerFactory.getLogger(PushService.class);

    private final PushSubscriptionRepository suscripciones;
    private final NotificacionRepository notificaciones;
    private final UsuarioRepository usuarios;
    private final ActivoRepository activos;
    private final RegistroRepository registros;
    private final ObjectMapper json;

    private final String publicKey;
    private final nl.martijndwars.webpush.PushService sender;

    public PushService(
            PushSubscriptionRepository suscripciones,
            NotificacionRepository notificaciones,
            UsuarioRepository usuarios,
            ActivoRepository activos,
            RegistroRepository registros,
            ObjectMapper json,
            @Value("${app.vapid-public-key:}") String vapidPublic,
            @Value("${app.vapid-private-key:}") String vapidPrivate,
            @Value("${app.vapid-subject:mailto:soporte@inventi.pe}") String subject) {
        this.suscripciones = suscripciones;
        this.notificaciones = notificaciones;
        this.usuarios = usuarios;
        this.activos = activos;
        this.registros = registros;
        this.json = json;

        if (Security.getProvider(BouncyCastleProvider.PROVIDER_NAME) == null) {
            Security.addProvider(new BouncyCastleProvider());
        }

        String pub = vapidPublic == null ? "" : vapidPublic.trim();
        String priv = vapidPrivate == null ? "" : vapidPrivate.trim();
        nl.martijndwars.webpush.PushService webPush = null;

        try {
            if (pub.isBlank() || priv.isBlank()) {
                KeyPairGenerator kpg = KeyPairGenerator.getInstance("EC", BouncyCastleProvider.PROVIDER_NAME);
                kpg.initialize(ECNamedCurveTable.getParameterSpec(Utils.CURVE));
                KeyPair kp = kpg.generateKeyPair();
                pub = Base64.getUrlEncoder().withoutPadding()
                        .encodeToString(Utils.encode((ECPublicKey) kp.getPublic()));
                priv = Base64.getUrlEncoder().withoutPadding()
                        .encodeToString(Utils.encode((ECPrivateKey) kp.getPrivate()));
                log.info("VAPID no configurado en entorno; usando par de claves efímero para esta sesión.");
            }
            webPush = new nl.martijndwars.webpush.PushService(pub, priv, subject);
            if (!Utils.verifyKeyPair(webPush.getPrivateKey(), webPush.getPublicKey())) {
                log.error("VAPID_PUBLIC_KEY y VAPID_PRIVATE_KEY no corresponden al mismo par.");
                webPush = null;
            }
        } catch (Exception e) {
            log.warn("No se pudo inicializar Web Push VAPID: {}", e.getMessage());
        }
        this.publicKey = pub;
        this.sender = webPush;
    }

    public String publicKey() {
        return publicKey;
    }

    public boolean habilitado() {
        return sender != null && !publicKey.isBlank();
    }

    @Transactional
    public PushSubscription suscribir(
            UUID usuarioId, String endpoint, String p256dh, String auth, String userAgent) {
        Optional<PushSubscription> existente = suscripciones.findByEndpoint(endpoint);
        PushSubscription sub = existente.orElseGet(PushSubscription::new);
        sub.usuarioId = usuarioId;
        sub.endpoint = endpoint.trim();
        sub.p256dh = p256dh.trim();
        sub.auth = auth.trim();
        sub.userAgent = userAgent == null ? "" : userAgent.substring(0, Math.min(250, userAgent.length()));
        return suscripciones.save(sub);
    }

    @Transactional
    public void desuscribir(UUID usuarioId, String endpoint) {
        if (endpoint != null && !endpoint.isBlank()) {
            suscripciones.deleteByEndpointAndUsuarioId(endpoint.trim(), usuarioId);
        }
    }

    @Transactional(readOnly = true)
    public List<Notificacion> listar(UUID usuarioId) {
        return notificaciones.findTop30ByUsuarioIdOrderByCreadoEnDesc(usuarioId);
    }

    @Transactional(readOnly = true)
    public long contarNoLeidas(UUID usuarioId) {
        return notificaciones.countByUsuarioIdAndLeidaFalse(usuarioId);
    }

    @Transactional
    public void marcarLeida(UUID usuarioId, UUID notificacionId) {
        Notificacion n = notificaciones
                .findById(notificacionId)
                .orElseThrow(
                        () -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Notificación no encontrada"));
        if (!n.usuarioId.equals(usuarioId)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "No puedes modificar esta notificación");
        }
        if (!n.leida) {
            n.leida = true;
            notificaciones.save(n);
        }
    }

    @Transactional
    public void marcarTodasLeidas(UUID usuarioId) {
        List<Notificacion> pendientes = notificaciones.findByUsuarioIdAndLeidaFalse(usuarioId);
        if (pendientes.isEmpty()) return;
        pendientes.forEach(n -> n.leida = true);
        notificaciones.saveAll(pendientes);
    }

    @Transactional
    public Map<String, Object> enviarPruebaConDetalle(UUID usuarioId) {
        Notificacion n = guardarNotificacion(
                usuarioId,
                "Notificaciones activas en InvenTI QR",
                "Recibirás avisos inmediatos cuando se reporten fallas o venzan garantías.",
                "/#/alertas",
                "sistema",
                null);
        List<PushSubscription> subs = suscripciones.findByUsuarioId(usuarioId);
        ResultadoEnvio res = enviarWebPushUsuarioDetallado(n, subs);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("ok", true);
        out.put("enviados", res.enviados());
        out.put("suscripciones", subs.size());
        if (!res.error().isBlank()) out.put("error", res.error());
        return out;
    }

    public int enviarPrueba(UUID usuarioId) {
        return (int) enviarPruebaConDetalle(usuarioId).get("enviados");
    }

    @Async
    public void notificarRoles(
            List<String> roles, String titulo, String cuerpo, String url, String tipo, String dedupKey) {
        List<UUID> ids = usuarios.findByRolInAndActivoTrue(roles).stream().map(u -> u.id).toList();
        notificarUsuariosSync(ids, titulo, cuerpo, url, tipo, dedupKey);
    }

    @Async
    public void notificarResponsable(
            String nombreResponsable, String titulo, String cuerpo, String url, String tipo) {
        if (nombreResponsable == null || nombreResponsable.isBlank()) return;
        usuarios.findFirstByNombreIgnoreCaseAndActivoTrue(nombreResponsable.trim())
                .ifPresent(u -> notificarUsuariosSync(List.of(u.id), titulo, cuerpo, url, tipo, null));
    }

    public void notificarUsuariosSync(
            List<UUID> usuarioIds,
            String titulo,
            String cuerpo,
            String url,
            String tipo,
            String dedupKey) {
        for (UUID uid : usuarioIds) {
            if (dedupKey != null && notificaciones.existsByUsuarioIdAndDedupKey(uid, dedupKey)) {
                continue;
            }
            Notificacion n = guardarNotificacion(uid, titulo, cuerpo, url, tipo, dedupKey);
            enviarWebPushUsuario(n);
        }
    }

    @Scheduled(cron = "0 0 8 * * *")
    public void revisarAlertasDiarias() {
        LocalDate hoy = LocalDate.now();
        LocalDate en30Dias = hoy.plusDays(30);
        List<Activo> todosActivos = activos.findAll();
        List<Registro> todosRegistros = registros.findAll();

        long garantiasPorVencer = todosActivos.stream()
                .filter(a -> !"de baja".equals(a.estadoOp)
                        && a.garantiaHasta != null
                        && !a.garantiaHasta.isBefore(hoy)
                        && !a.garantiaHasta.isAfter(en30Dias))
                .count();
        long mantenimientosVencidos = todosRegistros.stream()
                .filter(r -> "mantenimiento".equals(r.tipo)
                        && "abierta".equals(r.estado)
                        && r.proxima != null
                        && r.proxima.isBefore(hoy))
                .count();
        long fallasAbiertas = todosRegistros.stream()
                .filter(r -> "falla".equals(r.tipo) && "abierta".equals(r.estado))
                .count();

        if (garantiasPorVencer == 0 && mantenimientosVencidos == 0 && fallasAbiertas == 0) {
            return;
        }
        String cuerpo = String.format(
                "%d fallas abiertas, %d mantenimientos vencidos y %d garantías por vencer en ≤30 días.",
                fallasAbiertas, mantenimientosVencidos, garantiasPorVencer);
        String dedup = "resumen-diario-" + hoy;
        List<UUID> ids = usuarios.findByRolInAndActivoTrue(List.of("administrador", "tecnico"))
                .stream()
                .map(u -> u.id)
                .toList();
        notificarUsuariosSync(
                ids, "Resumen preventivo diario", cuerpo, "/#/alertas", "garantia", dedup);
    }

    private Notificacion guardarNotificacion(
            UUID usuarioId, String titulo, String cuerpo, String url, String tipo, String dedupKey) {
        Notificacion n = new Notificacion();
        n.usuarioId = usuarioId;
        n.titulo = recorta(titulo, 180);
        n.cuerpo = recorta(cuerpo, 500);
        n.url = url == null || url.isBlank() ? "/#/alertas" : recorta(url, 250);
        n.tipo = tipo == null ? "sistema" : tipo;
        n.dedupKey = dedupKey;
        return notificaciones.save(n);
    }

    private record ResultadoEnvio(int enviados, String error) {
    }

    private int enviarWebPushUsuario(Notificacion n) {
        return enviarWebPushUsuarioDetallado(n, suscripciones.findByUsuarioId(n.usuarioId)).enviados();
    }

    private ResultadoEnvio enviarWebPushUsuarioDetallado(Notificacion n, List<PushSubscription> subs) {
        if (!habilitado()) return new ResultadoEnvio(0, "VAPID no habilitado en el servidor");
        if (subs.isEmpty()) return new ResultadoEnvio(0, "");

        byte[] payload;
        try {
            Map<String, Object> onClick = Map.of(
                    "default", Map.of("operation", "openWindow", "url", n.url));
            Map<String, Object> notif = new LinkedHashMap<>();
            notif.put("title", n.titulo);
            notif.put("body", n.cuerpo);
            notif.put("icon", "/icons/icon-192x192.png");
            notif.put("badge", "/icons/icon-96x96.png");
            notif.put("tag", n.tipo + "-" + n.id);
            notif.put("data", Map.of("onActionClick", onClick, "notificacionId", n.id.toString()));
            payload = json.writeValueAsString(Map.of("notification", notif)).getBytes(StandardCharsets.UTF_8);
        } catch (Exception e) {
            log.warn("Error serializando payload Web Push: {}", e.getMessage());
            return new ResultadoEnvio(0, "Error serializando payload");
        }

        int enviados = 0;
        String ultimoError = "";
        for (PushSubscription sub : subs) {
            try {
                Notification msg = new Notification(sub.endpoint, sub.p256dh, sub.auth, payload);
                HttpResponse resp = sender.send(msg, Encoding.AES128GCM);
                int code = resp.getStatusLine().getStatusCode();
                String body = resp.getEntity() == null
                        ? ""
                        : EntityUtils.toString(resp.getEntity(), StandardCharsets.UTF_8);
                if (code == 404 || code == 410 || code == 401 || code == 403) {
                    log.warn(
                            "Eliminando suscripción push inválida ({}) para usuario {}: {}",
                            code,
                            n.usuarioId,
                            body);
                    suscripciones.delete(sub);
                    ultimoError = "Push rechazado (" + code + "): suscripción renovable";
                } else if (code >= 200 && code < 300) {
                    enviados++;
                } else {
                    log.warn("Respuesta push no exitosa ({}) para suscripción {}: {}", code, sub.id, body);
                    ultimoError = "Push rechazado (" + code + ")";
                }
            } catch (Exception e) {
                log.warn("Fallo enviando push a {}: {}", sub.id, e.getMessage());
                ultimoError = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
            }
        }
        return new ResultadoEnvio(enviados, ultimoError);
    }

    @Transactional(readOnly = true)
    public int contarSuscripciones(UUID usuarioId) {
        return suscripciones.findByUsuarioId(usuarioId).size();
    }

    private static String recorta(String v, int max) {
        if (v == null) return "";
        String t = v.trim();
        return t.length() <= max ? t : t.substring(0, max);
    }
}
