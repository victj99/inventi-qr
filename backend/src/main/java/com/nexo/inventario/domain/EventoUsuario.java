package com.nexo.inventario.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(
        name = "usuario_eventos",
        indexes = @Index(name = "idx_usuario_eventos_fecha", columnList = "fecha"))
public class EventoUsuario {

    @Id
    public UUID id = UUID.randomUUID();

    @Column(name = "usuario_id", nullable = false)
    public UUID usuarioId;

    @Column(name = "usuario_email", nullable = false, length = 255)
    public String usuarioEmail;

    @Column(nullable = false, length = 80)
    public String accion;

    @Column(length = 400)
    public String detalle = "";

    @Column(name = "actor_id")
    public UUID actorId;

    @Column(name = "actor_nombre", length = 120)
    public String actorNombre = "sistema";

    @Column(nullable = false)
    public Instant fecha = Instant.now();
}
