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
import java.util.List;
import java.util.Optional;
import java.util.UUID;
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
}
