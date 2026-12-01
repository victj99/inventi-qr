package com.nexo.inventario.controllers;

import com.lowagie.text.*;
import com.lowagie.text.pdf.PdfPCell;
import com.lowagie.text.pdf.PdfPTable;
import com.lowagie.text.pdf.PdfWriter;
import com.nexo.inventario.domain.*;
import com.nexo.inventario.repositories.ActivoRepository;
import com.nexo.inventario.repositories.AuditoriaRepository;
import com.nexo.inventario.repositories.LecturaRepository;
import com.nexo.inventario.repositories.RegistroRepository;
import com.nexo.inventario.security.PermisoInterceptor;
import com.nexo.inventario.security.RequirePermiso;
import jakarta.servlet.http.HttpServletResponse;
import java.awt.Color;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.*;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/reportes")
public class ReportesController {

    private final ActivoRepository activos;
    private final RegistroRepository registros;
    private final AuditoriaRepository auditorias;
    private final LecturaRepository lecturas;

    public ReportesController(
            ActivoRepository activos,
            RegistroRepository registros,
            AuditoriaRepository auditorias,
            LecturaRepository lecturas) {
        this.activos = activos;
        this.registros = registros;
        this.auditorias = auditorias;
        this.lecturas = lecturas;
    }

    private boolean ocultaResponsable() {
        return "consulta".equals(PermisoInterceptor.rol());
    }

    @GetMapping("/inventario.xlsx")
    @RequirePermiso("exportar")
    public void inventario(@RequestParam(required = false) String ubicacion, HttpServletResponse res)
            throws Exception {
        res.setContentType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet");
        res.setHeader("Content-Disposition", "attachment; filename=inventario.xlsx");
        try (XSSFWorkbook wb = new XSSFWorkbook()) {
            var sheet = wb.createSheet("Inventario");
            String[] cols = ocultaResponsable()
                    ? new String[] {
                            "Código",
                            "Tipo",
                            "Marca",
                            "Modelo",
                            "Serie",
                            "Compra",
                            "Garantía",
                            "Ubicación",
                            "Estado",
                            "Asignación"
                    }
                    : new String[] {
                            "Código",
                            "Tipo",
                            "Marca",
                            "Modelo",
                            "Serie",
                            "Compra",
                            "Garantía",
                            "Ubicación",
                            "Responsable",
                            "Estado",
                            "Asignación"
                    };
            var head = sheet.createRow(0);
            for (int i = 0; i < cols.length; i++)
                head.createCell(i).setCellValue(cols[i]);
            int r = 1;
            for (Activo a : activos.findAll()) {
                if (ubicacion != null && !ubicacion.isBlank() && !ubicacion.equals(a.ubicacion))
                    continue;
                var row = sheet.createRow(r++);
                int c = 0;
                row.createCell(c++).setCellValue(a.codigo);
                row.createCell(c++).setCellValue(n(a.tipo));
                row.createCell(c++).setCellValue(n(a.marca));
                row.createCell(c++).setCellValue(n(a.modelo));
                row.createCell(c++).setCellValue(n(a.serie));
                row.createCell(c++).setCellValue(a.compra == null ? "" : a.compra.toString());
                row.createCell(c++)
                        .setCellValue(a.garantiaHasta == null ? "sin fecha" : a.garantiaHasta.toString());
                row.createCell(c++).setCellValue(n(a.ubicacion));
                if (!ocultaResponsable())
                    row.createCell(c++).setCellValue(n(a.responsable));
                row.createCell(c++).setCellValue(a.estadoOp);
                row.createCell(c).setCellValue(a.asignacion);
            }
            wb.write(res.getOutputStream());
        }
    }

    @GetMapping("/registros.xlsx")
    @RequirePermiso("exportar")
    public void registros(HttpServletResponse res) throws Exception {
        res.setContentType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet");
        res.setHeader("Content-Disposition", "attachment; filename=fallas-mantenimientos.xlsx");
        Map<UUID, String> codigos = new HashMap<>();
        activos.findAll().forEach(a -> codigos.put(a.id, a.codigo));
        try (XSSFWorkbook wb = new XSSFWorkbook()) {
            var sheet = wb.createSheet("Registros");
            String[] cols = {
                    "Activo", "Tipo", "Estado", "Fecha", "Descripción", "Técnico", "Costo", "Próxima", "Cerrado"
            };
            var head = sheet.createRow(0);
            for (int i = 0; i < cols.length; i++)
                head.createCell(i).setCellValue(cols[i]);
            int r = 1;
            for (Registro g : registros.findAll()) {
                var row = sheet.createRow(r++);
                row.createCell(0).setCellValue(codigos.getOrDefault(g.activoId, "?"));
                row.createCell(1).setCellValue(n(g.tipo));
                row.createCell(2).setCellValue(n(g.estado));
                row.createCell(3).setCellValue(LocalDate.ofInstant(g.fecha, ZoneOffset.UTC).toString());
                row.createCell(4).setCellValue(n(g.descripcion));
                row.createCell(5).setCellValue(n(g.tecnico));
                row.createCell(6).setCellValue(g.costo == null ? "" : g.costo.toString());
                row.createCell(7).setCellValue(g.proxima == null ? "" : g.proxima.toString());
                row.createCell(8)
                        .setCellValue(
                                g.cerradaEn == null
                                        ? ""
                                        : LocalDate.ofInstant(g.cerradaEn, ZoneOffset.UTC).toString());
            }
            wb.write(res.getOutputStream());
        }
    }

    @GetMapping("/garantias.xlsx")
    @RequirePermiso("exportar")
    public void garantias(HttpServletResponse res) throws Exception {
        res.setContentType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet");
        res.setHeader("Content-Disposition", "attachment; filename=garantias.xlsx");
        LocalDate hoy = LocalDate.now();
        try (XSSFWorkbook wb = new XSSFWorkbook()) {
            var sheet = wb.createSheet("Garantías");
            String[] cols = { "Código", "Tipo", "Ubicación", "Garantía hasta", "Situación" };
            var head = sheet.createRow(0);
            for (int i = 0; i < cols.length; i++)
                head.createCell(i).setCellValue(cols[i]);
            int r = 1;
            for (Activo a : activos.findAll()) {
                String situacion = a.garantiaHasta == null
                        ? "Sin fecha registrada"
                        : a.garantiaHasta.isBefore(hoy)
                                ? "Vencida"
                                : !a.garantiaHasta.isAfter(hoy.plusDays(30)) ? "Vence en 30 días" : "Vigente";
                var row = sheet.createRow(r++);
                row.createCell(0).setCellValue(a.codigo);
                row.createCell(1).setCellValue(n(a.tipo));
                row.createCell(2).setCellValue(n(a.ubicacion));
                row.createCell(3).setCellValue(a.garantiaHasta == null ? "" : a.garantiaHasta.toString());
                row.createCell(4).setCellValue(situacion);
            }
            wb.write(res.getOutputStream());
        }
    }

    @GetMapping("/auditoria-{id}.pdf")
    @RequirePermiso("exportar")
    public void auditoriaPdf(@PathVariable UUID id, HttpServletResponse res) throws Exception {
        Auditoria a = auditorias
                .findById(id)
                .orElseThrow(
                        () -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Auditoría no encontrada"));
        java.util.List<Lectura> ls = lecturas.findByAuditoriaId(id);
        Set<UUID> leidos = new HashSet<>();
        ls.forEach(l -> leidos.add(l.activoId));
        Map<UUID, Activo> porId = new HashMap<>();
        activos.findAll().forEach(x -> porId.put(x.id, x));
        res.setContentType("application/pdf");
        res.setHeader(
                "Content-Disposition",
                "attachment; filename=auditoria-" + nombreArchivo(a.ubicacion) + ".pdf");
        Document doc = new Document(PageSize.A4, 40, 40, 50, 40);
        PdfWriter.getInstance(doc, res.getOutputStream());
        doc.open();
        doc.add(
                new Paragraph(
                        "Reporte de auditoría — " + a.ubicacion,
                        FontFactory.getFont(FontFactory.HELVETICA_BOLD, 16)));
        doc.add(
                new Paragraph("Inicio: " + a.inicio + "   Fin: " + (a.fin == null ? "en curso" : a.fin)));
        doc.add(
                new Paragraph(
                        "Estado: "
                                + a.estado
                                + "   Esperados: "
                                + a.esperados.size()
                                + "   Lecturas: "
                                + ls.size()));
        doc.add(Chunk.NEWLINE);
        PdfPTable t = new PdfPTable(new float[] { 2, 3, 2 });
        t.addCell("Código");
        t.addCell("Activo");
        t.addCell("Resultado");
        for (UUID esp : a.esperados) {
            Activo x = porId.get(esp);
            t.addCell(x == null ? "?" : x.codigo);
            t.addCell(x == null ? "?" : x.tipo + " " + n(x.marca));
            t.addCell(leidos.contains(esp) ? "Verificado" : "FALTANTE");
        }
        for (Lectura l : ls) {
            if (a.esperados.contains(l.activoId))
                continue;
            Activo x = porId.get(l.activoId);
            t.addCell(x == null ? "?" : x.codigo);
            t.addCell(x == null ? "?" : x.tipo + " " + n(x.marca));
            t.addCell("ADICIONAL (otra ubicación)");
        }
        doc.add(t);
        doc.close();
    }

    @GetMapping("/auditoria-{id}.xlsx")
    @RequirePermiso("exportar")
    public void auditoriaXlsx(@PathVariable UUID id, HttpServletResponse res) throws Exception {
        Auditoria a = auditorias
                .findById(id)
                .orElseThrow(
                        () -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Auditoría no encontrada"));
        java.util.List<Lectura> ls = lecturas.findByAuditoriaId(id);
        Map<UUID, Lectura> leidasPorActivo = new HashMap<>();
        ls.forEach(l -> leidasPorActivo.putIfAbsent(l.activoId, l));
        Map<UUID, Activo> porId = new HashMap<>();
        activos.findAll().forEach(x -> porId.put(x.id, x));

        long verificados = a.esperados.stream().filter(leidasPorActivo::containsKey).count();
        long faltantes = a.esperados.size() - verificados;
        long adicionales = ls.stream().filter(l -> !a.esperados.contains(l.activoId)).count();

        res.setContentType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet");
        res.setHeader(
                "Content-Disposition",
                "attachment; filename=discrepancias-" + nombreArchivo(a.ubicacion) + ".xlsx");

        try (XSSFWorkbook wb = new XSSFWorkbook()) {
            var resumen = wb.createSheet("Resumen");
            String[][] filasResumen = {
                { "Ubicación", n(a.ubicacion) },
                { "Estado", n(a.estado) },
                { "Inicio", String.valueOf(a.inicio) },
                { "Fin", a.fin == null ? "En curso" : String.valueOf(a.fin) },
                { "Esperados", String.valueOf(a.esperados.size()) },
                { "Verificados", String.valueOf(verificados) },
                { "Faltantes", String.valueOf(faltantes) },
                { "Adicionales (otra ubicación)", String.valueOf(adicionales) }
            };
            for (int i = 0; i < filasResumen.length; i++) {
                var row = resumen.createRow(i);
                row.createCell(0).setCellValue(filasResumen[i][0]);
                row.createCell(1).setCellValue(filasResumen[i][1]);
            }

            var disc = wb.createSheet("Discrepancias");
            String[] colsDisc = {
                "Tipo discrepancia", "Código", "Tipo", "Marca / Modelo", "Ubicación registrada", "Responsable"
            };
            var hDisc = disc.createRow(0);
            for (int i = 0; i < colsDisc.length; i++) hDisc.createCell(i).setCellValue(colsDisc[i]);
            int rd = 1;
            for (UUID esp : a.esperados) {
                if (leidasPorActivo.containsKey(esp)) continue;
                Activo x = porId.get(esp);
                var row = disc.createRow(rd++);
                row.createCell(0).setCellValue("FALTANTE");
                row.createCell(1).setCellValue(x == null ? "?" : n(x.codigo));
                row.createCell(2).setCellValue(x == null ? "?" : n(x.tipo));
                row.createCell(3).setCellValue(x == null ? "?" : (n(x.marca) + " " + n(x.modelo)).trim());
                row.createCell(4).setCellValue(x == null ? "" : n(x.ubicacion));
                row.createCell(5).setCellValue(ocultaResponsable() ? "" : (x == null ? "" : n(x.responsable)));
            }
            for (Lectura l : ls) {
                if (a.esperados.contains(l.activoId)) continue;
                Activo x = porId.get(l.activoId);
                var row = disc.createRow(rd++);
                row.createCell(0).setCellValue("ADICIONAL (otra ubicación)");
                row.createCell(1).setCellValue(x == null ? "?" : n(x.codigo));
                row.createCell(2).setCellValue(x == null ? "?" : n(x.tipo));
                row.createCell(3).setCellValue(x == null ? "?" : (n(x.marca) + " " + n(x.modelo)).trim());
                row.createCell(4).setCellValue(x == null ? "" : n(x.ubicacion));
                row.createCell(5).setCellValue(ocultaResponsable() ? "" : (x == null ? "" : n(x.responsable)));
            }

            var verif = wb.createSheet("Verificados");
            String[] colsVer = { "Código", "Tipo", "Marca / Modelo", "Leída en", "Origen" };
            var hVer = verif.createRow(0);
            for (int i = 0; i < colsVer.length; i++) hVer.createCell(i).setCellValue(colsVer[i]);
            int rv = 1;
            for (UUID esp : a.esperados) {
                Lectura l = leidasPorActivo.get(esp);
                if (l == null) continue;
                Activo x = porId.get(esp);
                var row = verif.createRow(rv++);
                row.createCell(0).setCellValue(x == null ? "?" : n(x.codigo));
                row.createCell(1).setCellValue(x == null ? "?" : n(x.tipo));
                row.createCell(2).setCellValue(x == null ? "?" : (n(x.marca) + " " + n(x.modelo)).trim());
                row.createCell(3).setCellValue(String.valueOf(l.leidaEn));
                row.createCell(4).setCellValue(n(l.origen));
            }
            wb.write(res.getOutputStream());
        }
    }

    @GetMapping("/inventario.pdf")
    @RequirePermiso("exportar")
    public void inventarioPdf(
            @RequestParam(required = false) String ubicacion, HttpServletResponse res)
            throws Exception {
        java.util.List<Activo> lista = activos.findAll().stream()
                .filter(a -> ubicacion == null || ubicacion.isBlank() || ubicacion.equals(a.ubicacion))
                .toList();
        boolean ocultar = ocultaResponsable();
        String[] cols = ocultar
                ? new String[] { "Código", "Tipo", "Equipo", "Ubicación", "Garantía", "Estado", "Asignación" }
                : new String[] {
                    "Código", "Tipo", "Equipo", "Ubicación", "Responsable", "Garantía", "Estado", "Asignación"
                };
        float[] widths = ocultar
                ? new float[] { 1.4f, 1.4f, 2.5f, 1.8f, 1.4f, 1.5f, 1.5f }
                : new float[] { 1.3f, 1.3f, 2.2f, 1.6f, 1.8f, 1.3f, 1.4f, 1.4f };

        res.setContentType("application/pdf");
        res.setHeader("Content-Disposition", "attachment; filename=inventario.pdf");
        Document doc = new Document(PageSize.A4.rotate(), 30, 30, 40, 30);
        PdfWriter.getInstance(doc, res.getOutputStream());
        doc.open();
        agregarCabeceraPdf(
                doc,
                "Inventario de Activos TI",
                "Total de activos incluidos: " + lista.size() + (ubicacion != null && !ubicacion.isBlank() ? " · Ubicación: " + ubicacion : ""));
        PdfPTable t = crearTablaPdf(cols, widths);
        for (Activo a : lista) {
            agregarCelda(t, a.codigo);
            agregarCelda(t, n(a.tipo));
            agregarCelda(t, (n(a.marca) + " " + n(a.modelo)).trim());
            agregarCelda(t, n(a.ubicacion));
            if (!ocultar) agregarCelda(t, n(a.responsable));
            agregarCelda(t, a.garantiaHasta == null ? "Sin fecha" : a.garantiaHasta.toString());
            agregarCelda(t, n(a.estadoOp));
            agregarCelda(t, n(a.asignacion));
        }
        doc.add(t);
        doc.close();
    }

    @GetMapping("/registros.pdf")
    @RequirePermiso("exportar")
    public void registrosPdf(HttpServletResponse res) throws Exception {
        Map<UUID, String> codigos = new HashMap<>();
        activos.findAll().forEach(a -> codigos.put(a.id, a.codigo));
        java.util.List<Registro> lista = registros.findAll();

        res.setContentType("application/pdf");
        res.setHeader("Content-Disposition", "attachment; filename=fallas-mantenimientos.pdf");
        Document doc = new Document(PageSize.A4.rotate(), 30, 30, 40, 30);
        PdfWriter.getInstance(doc, res.getOutputStream());
        doc.open();
        agregarCabeceraPdf(
                doc, "Fallas y Mantenimientos", "Registros totales: " + lista.size());
        PdfPTable t = crearTablaPdf(
                new float[] { 1.2f, 1.4f, 1.1f, 1.3f, 3.2f, 1.6f, 1.1f, 1.3f },
                new String[] { "Activo", "Tipo", "Estado", "Fecha", "Descripción", "Técnico", "Costo S/", "Próxima" });
        for (Registro g : lista) {
            agregarCelda(t, codigos.getOrDefault(g.activoId, "?"));
            agregarCelda(t, n(g.tipo));
            agregarCelda(t, n(g.estado));
            agregarCelda(t, LocalDate.ofInstant(g.fecha, ZoneOffset.UTC).toString());
            agregarCelda(t, n(g.descripcion));
            agregarCelda(t, n(g.tecnico));
            agregarCelda(t, g.costo == null ? "" : g.costo.toString());
            agregarCelda(t, g.proxima == null ? "" : g.proxima.toString());
        }
        doc.add(t);
        doc.close();
    }

    @GetMapping("/garantias.pdf")
    @RequirePermiso("exportar")
    public void garantiasPdf(HttpServletResponse res) throws Exception {
        LocalDate hoy = LocalDate.now();
        java.util.List<Activo> lista = activos.findAll();

        res.setContentType("application/pdf");
        res.setHeader("Content-Disposition", "attachment; filename=garantias.pdf");
        Document doc = new Document(PageSize.A4, 34, 34, 42, 34);
        PdfWriter.getInstance(doc, res.getOutputStream());
        doc.open();
        agregarCabeceraPdf(
                doc, "Estado de Garantías — InvenTI QR", "Fecha de corte: " + hoy + " · Activos: " + lista.size());
        PdfPTable t = crearTablaPdf(
                new float[] { 1.4f, 1.5f, 2.0f, 1.6f, 1.8f },
                new String[] { "Código", "Tipo", "Ubicación", "Garantía hasta", "Situación" });
        for (Activo a : lista) {
            String situacion = a.garantiaHasta == null
                    ? "Sin fecha registrada"
                    : a.garantiaHasta.isBefore(hoy)
                            ? "Vencida"
                            : !a.garantiaHasta.isAfter(hoy.plusDays(30)) ? "Vence en 30 días" : "Vigente";
            agregarCelda(t, a.codigo);
            agregarCelda(t, n(a.tipo));
            agregarCelda(t, n(a.ubicacion));
            agregarCelda(t, a.garantiaHasta == null ? "" : a.garantiaHasta.toString());
            agregarCelda(t, situacion);
        }
        doc.add(t);
        doc.close();
    }

    private static void agregarCabeceraPdf(Document doc, String titulo, String subtitulo)
            throws DocumentException {
        doc.add(new Paragraph(titulo, FontFactory.getFont(FontFactory.HELVETICA_BOLD, 15)));
        doc.add(new Paragraph(subtitulo, FontFactory.getFont(FontFactory.HELVETICA, 10, new Color(90, 105, 120))));
        doc.add(Chunk.NEWLINE);
    }

    private static PdfPTable crearTablaPdf(String[] cols, float[] widths) throws DocumentException {
        return crearTablaPdf(widths, cols);
    }

    private static PdfPTable crearTablaPdf(float[] widths, String[] cols) throws DocumentException {
        PdfPTable t = new PdfPTable(widths);
        t.setWidthPercentage(100);
        Font headFont = FontFactory.getFont(FontFactory.HELVETICA_BOLD, 9, Color.WHITE);
        Color headBg = new Color(15, 43, 66);
        for (String col : cols) {
            PdfPCell cell = new PdfPCell(new Phrase(col, headFont));
            cell.setBackgroundColor(headBg);
            cell.setPadding(6);
            t.addCell(cell);
        }
        return t;
    }

    private static void agregarCelda(PdfPTable t, String valor) {
        Font bodyFont = FontFactory.getFont(FontFactory.HELVETICA, 8.5f, new Color(25, 35, 45));
        PdfPCell cell = new PdfPCell(new Phrase(valor == null ? "" : valor, bodyFont));
        cell.setPadding(5);
        t.addCell(cell);
    }

    private static String n(String s) {
        return s == null ? "" : s;
    }

    /** Evita inyección de cabeceras y nombres raros en Content-Disposition. */
    private static String nombreArchivo(String valor) {
        String limpio = valor == null ? "" : valor.replaceAll("[^A-Za-z0-9._-]", "_");
        return limpio.isBlank() ? "sin-ubicacion" : limpio;
    }
}
