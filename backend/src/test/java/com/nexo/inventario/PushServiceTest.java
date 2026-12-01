package com.nexo.inventario;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.nexo.inventario.domain.Notificacion;
import com.nexo.inventario.domain.PushSubscription;
import com.nexo.inventario.repositories.ActivoRepository;
import com.nexo.inventario.repositories.NotificacionRepository;
import com.nexo.inventario.repositories.PushSubscriptionRepository;
import com.nexo.inventario.repositories.RegistroRepository;
import com.nexo.inventario.repositories.UsuarioRepository;
import com.nexo.inventario.services.PushService;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import nl.martijndwars.webpush.Encoding;
import nl.martijndwars.webpush.Notification;
import nl.martijndwars.webpush.Utils;
import org.bouncycastle.jce.ECNamedCurveTable;
import org.bouncycastle.jce.interfaces.ECPublicKey;
import org.bouncycastle.jce.provider.BouncyCastleProvider;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class PushServiceTest {

    @Mock PushSubscriptionRepository suscripciones;
    @Mock NotificacionRepository notificaciones;
    @Mock UsuarioRepository usuarios;
    @Mock ActivoRepository activos;
    @Mock RegistroRepository registros;

    private PushService push;

    @BeforeEach
    void setUp() {
        push = new PushService(
                suscripciones,
                notificaciones,
                usuarios,
                activos,
                registros,
                new ObjectMapper(),
                "",
                "",
                "mailto:soporte@inventi.pe");
    }

    @Test
    void generaClavesVapidEphemeralSiFaltan() {
        assertTrue(push.habilitado());
        assertFalse(push.publicKey().isBlank());
    }

    @Test
    void guardaNotificacionYEvitaDuplicadoPorDedupKey() {
        UUID uid = UUID.randomUUID();
        when(notificaciones.existsByUsuarioIdAndDedupKey(uid, "k-1")).thenReturn(false).thenReturn(true);
        when(notificaciones.save(any(Notificacion.class))).thenAnswer(i -> i.getArgument(0));
        when(suscripciones.findByUsuarioId(uid)).thenReturn(List.of());

        push.notificarUsuariosSync(List.of(uid), "Aviso", "Cuerpo", "/#/alertas", "garantia", "k-1");
        push.notificarUsuariosSync(List.of(uid), "Aviso", "Cuerpo", "/#/alertas", "garantia", "k-1");

        verify(notificaciones, times(1)).save(any(Notificacion.class));
    }

    @Test
    void registraSuscripcionReutilizandoEndpoint() {
        UUID uid = UUID.randomUUID();
        PushSubscription existente = new PushSubscription();
        when(suscripciones.findByEndpoint("https://push.example/1")).thenReturn(Optional.of(existente));
        when(suscripciones.save(any(PushSubscription.class))).thenAnswer(i -> i.getArgument(0));

        PushSubscription s = push.suscribir(uid, "https://push.example/1", "pub", "auth", "Chrome");
        assertEquals(uid, s.usuarioId);
        assertEquals("pub", s.p256dh);
    }

    @Test
    void preparaPeticionAes128GcmConVapidParaFcmYApple() throws Exception {
        KeyPairGenerator kpg = KeyPairGenerator.getInstance("EC", BouncyCastleProvider.PROVIDER_NAME);
        kpg.initialize(ECNamedCurveTable.getParameterSpec(Utils.CURVE));
        KeyPair clientKp = kpg.generateKeyPair();
        String clientPub = Base64.getUrlEncoder().withoutPadding()
                .encodeToString(Utils.encode((ECPublicKey) clientKp.getPublic()));
        byte[] authBytes = new byte[16];
        new SecureRandom().nextBytes(authBytes);
        String clientAuth = Base64.getUrlEncoder().withoutPadding().encodeToString(authBytes);

        KeyPair serverKp = kpg.generateKeyPair();
        String serverPub = Base64.getUrlEncoder().withoutPadding()
                .encodeToString(Utils.encode((ECPublicKey) serverKp.getPublic()));
        String serverPriv = Base64.getUrlEncoder().withoutPadding()
                .encodeToString(Utils.encode((org.bouncycastle.jce.interfaces.ECPrivateKey) serverKp.getPrivate()));

        var sender = new nl.martijndwars.webpush.PushService(
                serverPub, serverPriv, "mailto:soporte@inventi.pe");

        // Verificar que con Encoding.AES128GCM no lanza error y reescribe fcm/send -> wp
        Notification fcmMsg = new Notification(
                "https://fcm.googleapis.com/fcm/send/test-token",
                clientPub,
                clientAuth,
                "{\"notification\":{\"title\":\"Test\"}}".getBytes());
        var post = sender.preparePost(fcmMsg, Encoding.AES128GCM);
        assertTrue(post.getURI().toString().contains("/wp/test-token"));
        assertEquals("aes128gcm", post.getFirstHeader("Content-Encoding").getValue());
        assertTrue(post.getFirstHeader("Authorization").getValue().startsWith("vapid t="));
    }
}
