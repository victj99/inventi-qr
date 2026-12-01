package com.nexo.inventario;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

import com.nexo.inventario.domain.Activo;
import com.nexo.inventario.domain.Area;
import com.nexo.inventario.repositories.ActivoRepository;
import com.nexo.inventario.repositories.AreaRepository;
import com.nexo.inventario.services.AreaService;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class AreaServiceTest {

    @Mock AreaRepository areas;
    @Mock ActivoRepository activos;

    @Test
    void renombrarAreaPropagaUbicacionEnActivos() {
        Area area = new Area();
        area.id = UUID.randomUUID();
        area.nombre = "Almacén";

        Activo a = new Activo();
        a.codigo = "TI-0006";
        a.ubicacion = "Almacén";

        when(areas.findById(area.id)).thenReturn(Optional.of(area));
        when(areas.findByNombreIgnoreCase("Almacén Central")).thenReturn(Optional.empty());
        when(activos.findByUbicacion("Almacén")).thenReturn(List.of(a));
        when(areas.save(any(Area.class))).thenAnswer(i -> i.getArgument(0));

        AreaService svc = new AreaService(areas, activos);
        Area editada = svc.editar(area.id, "Almacén Central", "Sede principal", "Pedro", true);

        assertEquals("Almacén Central", editada.nombre);
        assertEquals("Almacén Central", a.ubicacion);
        verify(activos).saveAll(List.of(a));
    }
}
