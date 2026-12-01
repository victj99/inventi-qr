package com.nexo.inventario.controllers;

import com.nexo.inventario.security.RequirePermiso;
import com.nexo.inventario.services.IaService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.UUID;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/ia")
public class IaController {

    private final IaService ia;

    public IaController(IaService ia) {
        this.ia = ia;
    }

    public record DiagnosticoReq(
            @NotNull(message = "obligatorio") UUID activoId,
            @NotBlank(message = "obligatorio")
                    @Size(max = 2000, message = "máximo 2000 caracteres")
                    String descripcion) {
    }

    public record ConsultaReq(
            @NotBlank(message = "obligatorio")
                    @Size(max = 500, message = "máximo 500 caracteres")
                    String pregunta) {
    }

    @PostMapping("/diagnosticar-falla")
    @RequirePermiso("falla")
    public IaService.DiagnosticoRes diagnosticar(@Valid @RequestBody DiagnosticoReq req) {
        return ia.diagnosticarFalla(req.activoId(), req.descripcion());
    }

    @PostMapping("/consultar")
    @RequirePermiso("ver")
    public IaService.ConsultaRes consultar(@Valid @RequestBody ConsultaReq req) {
        return ia.consultar(req.pregunta());
    }
}
