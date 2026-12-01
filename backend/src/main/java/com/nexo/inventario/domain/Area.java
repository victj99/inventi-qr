package com.nexo.inventario.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "areas")
public class Area {

    @Id
    public UUID id = UUID.randomUUID();

    @Column(unique = true, nullable = false, length = 120)
    public String nombre;

    @Column(length = 250)
    public String descripcion = "";

    @Column(name = "responsable_sugerido", length = 120)
    public String responsableSugerido = "";

    @Column(nullable = false, columnDefinition = "boolean default true")
    public boolean activa = true;

    public Instant creadoEn = Instant.now();
}
