package com.nexo.inventario;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.nexo.inventario.domain.Activo;
import com.nexo.inventario.domain.Registro;
import com.nexo.inventario.repositories.ActivoRepository;
import com.nexo.inventario.repositories.RegistroRepository;
import com.nexo.inventario.services.IaService;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class IaServiceTest {

    @Mock ActivoRepository activos;
    @Mock RegistroRepository registros;

    @Test
    void diagnosticoLocalClasificaImpresoraConUrgenciaAlta() {
        Activo a = new Activo();
        a.id = UUID.randomUUID();
        a.codigo = "TI-0004";
        a.tipo = "Impresora";
        a.marca = "HP";
        a.modelo = "LaserJet M404";
        a.estadoOp = "averiado";

        when(activos.findById(a.id)).thenReturn(Optional.of(a));
        when(registros.findByActivoId(a.id)).thenReturn(List.of());

        IaService svc = new IaService(activos, registros, new ObjectMapper(), "", "gemini-2.5-flash");
        var res = svc.diagnosticarFalla(a.id, "No imprime y atasca el papel");

        assertEquals("Impresión y alimentación de papel", res.categoria());
        assertEquals("alta", res.urgencia());
        assertEquals("local", res.origen());
        assertFalse(res.pasosPrevios().isEmpty());
    }

    @Test
    void consultaLocalGarantiasSinExponerResponsables() {
        Activo a = new Activo();
        a.id = UUID.randomUUID();
        a.codigo = "TI-0001";
        a.tipo = "Laptop";
        a.marca = "Dell";
        a.modelo = "Latitude 5420";
        a.responsable = "Ana Torres Secreta";
        a.garantiaHasta = LocalDate.now().plusDays(10);

        Registro r = new Registro();
        r.id = UUID.randomUUID();
        r.activoId = a.id;
        r.tipo = "mantenimiento";
        r.estado = "cerrada";
        r.fecha = Instant.now();
        r.costo = new BigDecimal("120.00");

        when(activos.findAll()).thenReturn(List.of(a));
        when(registros.findAll()).thenReturn(List.of(r));

        IaService svc = new IaService(activos, registros, new ObjectMapper(), "", "gemini-2.5-flash");
        var res = svc.consultar("¿Qué equipos tienen garantía por vencer?");

        assertTrue(res.respuesta().contains("TI-0001"));
        assertFalse(res.respuesta().contains("Ana Torres Secreta"));
        assertEquals(1, res.activosRelacionados().size());
        assertEquals("local", res.origen());
    }
}
