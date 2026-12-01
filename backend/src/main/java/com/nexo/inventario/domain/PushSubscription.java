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
        name = "push_subscriptions",
        indexes = @Index(name = "idx_push_sub_usuario", columnList = "usuario_id"))
public class PushSubscription {

    @Id
    public UUID id = UUID.randomUUID();

    @Column(name = "usuario_id", nullable = false)
    public UUID usuarioId;

    @Column(unique = true, nullable = false, columnDefinition = "TEXT")
    public String endpoint;

    @Column(nullable = false, columnDefinition = "TEXT")
    public String p256dh;

    @Column(nullable = false, columnDefinition = "TEXT")
    public String auth;

    @Column(length = 250)
    public String userAgent;

    public Instant creadoEn = Instant.now();
}
