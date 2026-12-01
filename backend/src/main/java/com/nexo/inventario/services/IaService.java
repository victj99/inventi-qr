package com.nexo.inventario.services;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.nexo.inventario.domain.Activo;
import com.nexo.inventario.domain.Registro;
import com.nexo.inventario.repositories.ActivoRepository;
import com.nexo.inventario.repositories.RegistroRepository;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.client.RestClient;
import org.springframework.web.server.ResponseStatusException;

/**
 * Extensión RF15 (solo lectura, sin PII): diagnostica fallas y responde consultas agregadas del
 * inventario usando Gemini/Gemma si AI_API_KEY está configurada, o un motor heurístico local.
 */
@Service
public class IaService {

    private static final Logger log = LoggerFactory.getLogger(IaService.class);
    private static final Pattern CODIGO_PATTERN = Pattern.compile("\\bTI-[A-Za-z0-9-]+\\b");

    private final ActivoRepository activos;
    private final RegistroRepository registros;
    private final ObjectMapper json;
    private final RestClient http;
    private final String apiKey;
    private final String model;

    public IaService(
            ActivoRepository activos,
            RegistroRepository registros,
            ObjectMapper json,
            @Value("${app.ai-api-key:}") String apiKey,
            @Value("${app.ai-model:gemini-2.5-flash}") String model) {
        this.activos = activos;
        this.registros = registros;
        this.json = json;
        this.apiKey = apiKey == null ? "" : apiKey.trim();
        this.model = model == null || model.isBlank() ? "gemini-2.5-flash" : model.trim();
        SimpleClientHttpRequestFactory rf = new SimpleClientHttpRequestFactory();
        rf.setConnectTimeout(4000);
        rf.setReadTimeout(12000);
        this.http = RestClient.builder().requestFactory(rf).build();
    }

    public record DiagnosticoRes(
            String categoria,
            String urgencia,
            String resumen,
            List<String> pasosPrevios,
            String origen) {
    }

    public record ConsultaRes(
            String respuesta, List<Map<String, String>> activosRelacionados, String origen) {
    }

    @Transactional(readOnly = true)
    public DiagnosticoRes diagnosticarFalla(UUID activoId, String descripcion) {
        String desc = descripcion == null ? "" : descripcion.trim();
        if (desc.isEmpty()) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST, "Describe la falla antes de solicitar el análisis.");
        }
        Activo a = activos.findById(activoId)
                .orElseThrow(
                        () -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Activo no encontrado"));
        List<Registro> historialEquipo = registros.findByActivoId(activoId);

        if (!apiKey.isEmpty()) {
            try {
                DiagnosticoRes llm = diagnosticarConGemini(a, historialEquipo, desc);
                if (llm != null) return llm;
            } catch (Exception e) {
                log.warn("Fallback local en diagnosticarFalla tras error externo: {}", e.getMessage());
            }
        }
        return diagnosticarLocal(a, historialEquipo, desc);
    }

    @Transactional(readOnly = true)
    public ConsultaRes consultar(String pregunta) {
        String q = pregunta == null ? "" : pregunta.trim();
        if (q.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Escribe una consulta.");
        }
        List<Activo> todosActivos = activos.findAll();
        List<Registro> todosRegistros = registros.findAll();

        if (!apiKey.isEmpty()) {
            try {
                String texto = consultarConGemini(todosActivos, todosRegistros, q);
                if (texto != null && !texto.isBlank()) {
                    return new ConsultaRes(texto.trim(), detectarRelacionados(texto, todosActivos), "ia");
                }
            } catch (Exception e) {
                log.warn("Fallback local en consultar tras error externo: {}", e.getMessage());
            }
        }
        return consultarLocal(todosActivos, todosRegistros, q);
    }

    private DiagnosticoRes diagnosticarConGemini(
            Activo a, List<Registro> regs, String descripcion) throws Exception {
        long fallasPrevias = regs.stream().filter(r -> "falla".equals(r.tipo)).count();
        // Solo datos técnicos, nunca nombres de responsables ni correos.
        String prompt = String.format(
                "Eres un asistente de soporte TI. Responde ÚNICAMENTE con un objeto JSON válido sin markdown ni texto adicional, "
                        + "con las claves exactas: categoria (string corto), urgencia (alta|media|baja), resumen (1 frase en español), "
                        + "pasosPrevios (array de 3 strings cortos con comprobaciones seguras para el usuario).\n"
                        + "Equipo: codigo=%s, tipo=%s, marca=%s, modelo=%s, estado=%s, fallas_previas=%d.\n"
                        + "Descripción reportada: %s",
                safe(a.codigo), safe(a.tipo), safe(a.marca), safe(a.modelo), safe(a.estadoOp), fallasPrevias, descripcion);

        String raw = llamarGemini(prompt);
        if (raw == null || raw.isBlank()) return null;
        String clean = extraerJson(raw);
        JsonNode node = json.readTree(clean);
        String cat = node.path("categoria").asText("").trim();
        String urg = node.path("urgencia").asText("media").trim().toLowerCase(Locale.ROOT);
        if (!List.of("alta", "media", "baja").contains(urg)) urg = "media";
        String res = node.path("resumen").asText("").trim();
        List<String> pasos = new ArrayList<>();
        if (node.path("pasosPrevios").isArray()) {
            node.path("pasosPrevios").forEach(p -> {
                String txt = p.asText("").trim();
                if (!txt.isEmpty()) pasos.add(txt);
            });
        }
        if (cat.isEmpty() || pasos.isEmpty()) return null;
        return new DiagnosticoRes(cat, urg, res, pasos, "ia");
    }

    private String consultarConGemini(
            List<Activo> todosActivos, List<Registro> todosRegistros, String pregunta) throws Exception {
        LocalDate hoy = LocalDate.now();
        List<Map<String, Object>> catalogoAnonimo = new ArrayList<>();
        for (Activo a : todosActivos) {
            if ("de baja".equals(a.estadoOp)) continue;
            List<Registro> regs = todosRegistros.stream().filter(r -> r.activoId.equals(a.id)).toList();
            Prioridad.Resultado p = Prioridad.calcular(a, regs, hoy);
            BigDecimal gasto = regs.stream()
                    .map(r -> r.costo == null ? BigDecimal.ZERO : r.costo)
                    .reduce(BigDecimal.ZERO, BigDecimal::add);
            long fallasAbiertas = regs.stream()
                    .filter(r -> "falla".equals(r.tipo) && "abierta".equals(r.estado))
                    .count();

            Map<String, Object> row = new LinkedHashMap<>();
            row.put("codigo", a.codigo);
            row.put("tipo", a.tipo);
            row.put("equipo", (safe(a.marca) + " " + safe(a.modelo)).trim());
            row.put("ubicacion", a.ubicacion);
            row.put("estado", a.estadoOp);
            row.put("garantiaHasta", a.garantiaHasta == null ? "sin_fecha" : a.garantiaHasta.toString());
            row.put("fallasAbiertas", fallasAbiertas);
            row.put("gastoMantenimiento", gasto);
            row.put("prioridadRenovacion", p.score());
            catalogoAnonimo.add(row);
        }
        String contexto = json.writeValueAsString(catalogoAnonimo);
        String prompt = "Eres el asistente de análisis del sistema InvenTI QR (solo lectura). "
                + "Responde en español de forma clara, breve y basada SOLO en los datos siguientes (cita siempre los códigos TI-XXXX exactos). "
                + "No inventes datos ni nombres de personas.\n"
                + "Fecha actual: " + hoy + "\n"
                + "Datos del parque TI (sin datos personales): " + contexto + "\n"
                + "Pregunta del usuario: " + pregunta;
        return llamarGemini(prompt);
    }

    private String llamarGemini(String prompt) throws Exception {
        String endpoint = "https://generativelanguage.googleapis.com/v1beta/models/"
                + model
                + ":generateContent?key="
                + apiKey;
        Map<String, Object> body = Map.of(
                "contents", List.of(Map.of("parts", List.of(Map.of("text", prompt)))));

        String resp = http.post()
                .uri(endpoint)
                .contentType(MediaType.APPLICATION_JSON)
                .body(body)
                .retrieve()
                .body(String.class);

        if (resp == null) return null;
        JsonNode root = json.readTree(resp);
        JsonNode textNode = root.path("candidates").path(0).path("content").path("parts").path(0).path("text");
        return textNode.isMissingNode() ? null : textNode.asText();
    }

    public DiagnosticoRes diagnosticarLocal(Activo a, List<Registro> regs, String descripcion) {
        String d = descripcion.toLowerCase(Locale.ROOT);
        String tipo = safe(a.tipo).toLowerCase(Locale.ROOT);
        String categoria = "Hardware general";
        List<String> pasos = new ArrayList<>();

        if (contiene(d, "imprime", "papel", "atasco", "tóner", "toner", "tinta", "mancha")
                || tipo.contains("impresora")) {
            categoria = "Impresión y alimentación de papel";
            pasos.add("Verificar que no queden restos de papel en la bandeja ni rodillos.");
            pasos.add("Comprobar nivel de tóner/tinta y estado de cola de impresión.");
            pasos.add("Reiniciar la impresora y verificar conexión USB o de red.");
        } else if (contiene(d, "wifi", "red", "internet", "ip", "conecta", "lento", "cable", "puerto")
                || tipo.contains("router")) {
            categoria = "Conectividad y red";
            pasos.add("Comprobar luces de enlace/puerto o conexión Wi-Fi en otro equipo.");
            pasos.add("Reiniciar el adaptador o verificar que el cable de red esté firme.");
            pasos.add("Registrar si la pérdida de red afecta a toda el área o solo al equipo.");
        } else if (contiene(d, "enciende", "bater", "carga", "cargador", "apaga", "corriente", "energ")) {
            categoria = "Energía y alimentación";
            pasos.add("Probar el cargador o cable de poder en otro tomacorriente verificado.");
            pasos.add("Verificar si el LED de carga enciende al conectar el adaptador.");
            pasos.add("No forzar el encendido si percibes sobrecalentamiento; esperar revisión técnica.");
        } else if (contiene(d, "pantalla", "monitor", "parpadea", "imagen", "hdmi", "vga", "negra")
                || tipo.contains("monitor")) {
            categoria = "Pantalla y video";
            pasos.add("Revisar firmeza del cable HDMI/DisplayPort/VGA en ambos extremos.");
            pasos.add("Comprobar si el monitor recibe energía e intentar cambiar de entrada.");
            pasos.add("Probar con un cable alternativo si está disponible.");
        } else if (contiene(d, "escanea", "lector", "código", "laser", "usb") || tipo.contains("lector")) {
            categoria = "Periférico y captura";
            pasos.add("Reconectar el lector en otro puerto USB o validar carga inalámbrica.");
            pasos.add("Limpiar el lente del lector con un paño seco libre de pelusa.");
            pasos.add("Probar la lectura sobre una etiqueta de prueba en bloque de notas.");
        } else if (contiene(d, "sistema", "windows", "lento", "bloquea", "disco", "error", "pantalla azul")) {
            categoria = "Sistema operativo y software";
            pasos.add("Guardar trabajos pendientes y anotar el código o mensaje exacto del error.");
            pasos.add("Reiniciar el equipo una vez para descartar bloqueo temporal.");
            pasos.add("Evitar reinstalar aplicaciones por cuenta propia hasta la revisión de TI.");
        } else {
            pasos.add("Anotar desde cuándo ocurre el síntoma y si hubo algún golpe o corte eléctrico.");
            pasos.add("Verificar cables de energía y datos antes de mover el equipo de ubicación.");
            pasos.add("Adjuntar una fotografía del síntoma para agilizar la atención de soporte.");
        }

        boolean critico = contiene(d, "no enciende", "humo", "chispa", "quemado", "bloqueado", "no imprime", "caída", "urgente")
                || "averiado".equals(a.estadoOp);
        long fallasPrevias = regs.stream().filter(r -> "falla".equals(r.tipo)).count();
        String urgencia = critico ? "alta" : (fallasPrevias >= 1 || contiene(d, "falla", "intermitente", "error") ? "media" : "baja");
        String resumen = String.format(
                "Posible incidencia en %s (%s). Prioridad sugerida: %s%s.",
                categoria.toLowerCase(Locale.ROOT),
                a.codigo,
                urgencia,
                fallasPrevias > 0 ? " · equipo con " + fallasPrevias + " falla(s) previa(s)" : "");
        return new DiagnosticoRes(categoria, urgencia, resumen, pasos, "local");
    }

    public ConsultaRes consultarLocal(List<Activo> todos, List<Registro> regs, String pregunta) {
        String q = pregunta.toLowerCase(Locale.ROOT);
        LocalDate hoy = LocalDate.now();
        LocalDate en30 = hoy.plusDays(30);
        List<Activo> relacionados = new ArrayList<>();
        StringBuilder sb = new StringBuilder();

        if (contiene(q, "garant", "venc", "soporte")) {
            List<Activo> vencidas = todos.stream()
                    .filter(a -> !"de baja".equals(a.estadoOp) && a.garantiaHasta != null && a.garantiaHasta.isBefore(hoy))
                    .toList();
            List<Activo> proximas = todos.stream()
                    .filter(a -> !"de baja".equals(a.estadoOp) && a.garantiaHasta != null && !a.garantiaHasta.isBefore(hoy) && !a.garantiaHasta.isAfter(en30))
                    .toList();
            List<Activo> sinFecha = todos.stream()
                    .filter(a -> !"de baja".equals(a.estadoOp) && a.garantiaHasta == null)
                    .toList();
            relacionados.addAll(vencidas);
            relacionados.addAll(proximas);
            sb.append(String.format(
                    "Garantías del inventario activo: %d vencidas, %d por vencer en ≤30 días y %d sin fecha registrada.",
                    vencidas.size(), proximas.size(), sinFecha.size()));
            if (!vencidas.isEmpty()) {
                sb.append(" Vencidas: ").append(codigos(vencidas, 5)).append(".");
            }
            if (!proximas.isEmpty()) {
                sb.append(" Próximas: ").append(codigos(proximas, 5)).append(".");
            }
        } else if (contiene(q, "falla", "averi", "inciden", "mantenim", "costo", "gasto")) {
            List<Registro> abiertas = regs.stream().filter(r -> "abierta".equals(r.estado)).toList();
            BigDecimal gastoTotal = regs.stream()
                    .map(r -> r.costo == null ? BigDecimal.ZERO : r.costo)
                    .reduce(BigDecimal.ZERO, BigDecimal::add);
            Set<UUID> ids = new LinkedHashSet<>();
            abiertas.forEach(r -> ids.add(r.activoId));
            todos.stream().filter(a -> ids.contains(a.id)).forEach(relacionados::add);
            sb.append(String.format(
                    "Hay %d registros abiertos (%d fallas y %d mantenimientos) y un gasto acumulado de S/ %s.",
                    abiertas.size(),
                    abiertas.stream().filter(r -> "falla".equals(r.tipo)).count(),
                    abiertas.stream().filter(r -> "mantenimiento".equals(r.tipo)).count(),
                    gastoTotal));
            if (!relacionados.isEmpty()) {
                sb.append(" Equipos con atención abierta: ").append(codigos(relacionados, 6)).append(".");
            }
        } else if (contiene(q, "renov", "prioridad", "obsol", "reemplaz", "antig")) {
            List<Map.Entry<Activo, Prioridad.Resultado>> ranking = todos.stream()
                    .filter(a -> !"de baja".equals(a.estadoOp))
                    .map(a -> Map.entry(
                            a,
                            Prioridad.calcular(
                                    a, regs.stream().filter(r -> r.activoId.equals(a.id)).toList(), hoy)))
                    .sorted(Comparator.comparingInt((Map.Entry<Activo, Prioridad.Resultado> e) -> e.getValue().score()).reversed())
                    .limit(5)
                    .toList();
            ranking.forEach(e -> relacionados.add(e.getKey()));
            sb.append("Top equipos por puntaje de renovación (0–110): ");
            List<String> partes = new ArrayList<>();
            for (var e : ranking) {
                partes.add(e.getKey().codigo + " (" + e.getValue().score() + " pts · " + e.getValue().nivel() + ")");
            }
            sb.append(String.join(", ", partes)).append(".");
        } else {
            long activosOp = todos.stream().filter(a -> "operativo".equals(a.estadoOp)).count();
            long averiados = todos.stream().filter(a -> "averiado".equals(a.estadoOp)).count();
            long enMant = todos.stream().filter(a -> "en mantenimiento".equals(a.estadoOp)).count();
            long asignados = todos.stream().filter(a -> "asignado".equals(a.asignacion)).count();
            sb.append(String.format(
                    "Resumen actual: %d activos registrados (%d operativos, %d en mantenimiento, %d averiados) y %d asignados.",
                    todos.size(), activosOp, enMant, averiados, asignados));
            todos.stream()
                    .filter(a -> "averiado".equals(a.estadoOp) || "en mantenimiento".equals(a.estadoOp))
                    .limit(5)
                    .forEach(relacionados::add);
            if (!relacionados.isEmpty()) {
                sb.append(" Requieren seguimiento: ").append(codigos(relacionados, 5)).append(".");
            }
        }

        List<Map<String, String>> refs = relacionados.stream()
                .limit(6)
                .map(a -> Map.of(
                        "id", a.id.toString(),
                        "codigo", a.codigo,
                        "nombre", (safe(a.tipo) + " " + safe(a.marca) + " " + safe(a.modelo)).trim()))
                .toList();
        return new ConsultaRes(sb.toString(), refs, "local");
    }

    private static List<Map<String, String>> detectarRelacionados(String texto, List<Activo> todos) {
        Set<String> encontrados = new LinkedHashSet<>();
        Matcher m = CODIGO_PATTERN.matcher(texto);
        while (m.find()) encontrados.add(m.group().toUpperCase(Locale.ROOT));
        List<Map<String, String>> out = new ArrayList<>();
        for (Activo a : todos) {
            if (encontrados.contains(a.codigo.toUpperCase(Locale.ROOT))) {
                out.add(Map.of(
                        "id", a.id.toString(),
                        "codigo", a.codigo,
                        "nombre", (safe(a.tipo) + " " + safe(a.marca) + " " + safe(a.modelo)).trim()));
            }
            if (out.size() >= 6) break;
        }
        return out;
    }

    private static String codigos(List<Activo> list, int max) {
        return list.stream().limit(max).map(a -> a.codigo).reduce((a, b) -> a + ", " + b).orElse("");
    }

    private static boolean contiene(String texto, String... palabras) {
        for (String p : palabras) {
            if (texto.contains(p)) return true;
        }
        return false;
    }

    private static String extraerJson(String raw) {
        String s = raw.trim();
        int ini = s.indexOf('{');
        int fin = s.lastIndexOf('}');
        return (ini >= 0 && fin > ini) ? s.substring(ini, fin + 1) : s;
    }

    private static String safe(String s) {
        return s == null ? "" : s;
    }
}
