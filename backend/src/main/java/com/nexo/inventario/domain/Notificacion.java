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
        name = "notificaciones",
        indexes = {
            @Index(name = "idx_notif_usuario_fecha", columnList = "usuario_id, creado_en"),
            @Index(name = "idx_notif_dedup", columnList = "usuario_id, dedup_key")
        })
public class Notificacion {

    @Id
    public UUID id = UUID.randomUUID();

    @Column(name = "usuario_id", nullable = false)
    public UUID usuarioId;

    @Column(nullable = false, length = 180)
    public String titulo;

    @Column(nullable = false, length = 500)
    public String cuerpo;

    @Column(length = 250)
    public String url;

    @Column(nullable = false, length = 30)
    public String tipo = "sistema";

    @Column(nullable = false, columnDefinition = "boolean default false")
    public boolean leida = false;

    @Column(name = "dedup_key", length = 160)
    public String dedupKey;

    @Column(name = "creado_en", nullable = false)
    public Instant creadoEn = Instant.now();
}
