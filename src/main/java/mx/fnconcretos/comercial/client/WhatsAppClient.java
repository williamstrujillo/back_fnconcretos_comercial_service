package mx.fnconcretos.comercial.client;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import mx.fnconcretos.comercial.dto.response.WhatsAppDestinatarioResultado;
import mx.fnconcretos.comercial.exception.EstadoInvalidoException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Cliente hacia la API de WhatsApp Business de Meta (Cloud API) para notificar a clientes finales
 * (ej. "tu cotizacion ya esta lista"). A diferencia de ComercialClient/CatalogoClient/NotificacionClient
 * (llamadas entre microservicios propios con el JWT del usuario), este es un servicio externo de
 * terceros con su propio token.
 *
 * La credencial real (baseUrl/phoneNumberId/accessToken) se resuelve en CADA llamada vía
 * AuthClient.obtenerCredencialesWhatsappActivas() (gestión de claves, ver auth-service
 * ConfiguracionWhatsappService) -- pedido explicito del usuario (2026-12-09): que todo pase por la
 * tabla de credenciales en vez del application.properties fijo. Se cachea CACHE_TTL_SEGUNDOS para
 * no golpear auth-service en cada mensaje. Si auth-service no tiene ninguna credencial activa
 * configurada todavia (null) o la llamada falla, cae de regreso a whatsapp.base-url/phone-number-id/
 * access-token (application.properties) -- nunca se quitaron esas properties, quedan como
 * respaldo/historial, ver WHATSAPP_* en application.properties.
 *
 * Un mensaje de negocio hacia un numero que no le ha escrito a la cuenta en las ultimas 24h SOLO
 * puede enviarse como "template" (plantilla) previamente aprobada por Meta — no se puede mandar
 * texto libre. Ver plantilla "cotizacion_lista" (es_MX, categoria UTILITY).
 */
@Slf4j
@Component
public class WhatsAppClient {

    private static final long CACHE_TTL_SEGUNDOS = 60;

    private final AuthClient authClient;
    private final String baseUrlRespaldo;
    private final String phoneNumberIdRespaldo;
    private final String accessTokenRespaldo;
    private final ObjectMapper objectMapper = new ObjectMapper();

    private volatile Credenciales credencialesCacheadas;
    private volatile Instant cacheadasEn;

    public WhatsAppClient(AuthClient authClient,
                           @Value("${whatsapp.base-url}") String baseUrlRespaldo,
                           @Value("${whatsapp.phone-number-id}") String phoneNumberIdRespaldo,
                           @Value("${whatsapp.access-token}") String accessTokenRespaldo) {
        this.authClient = authClient;
        this.baseUrlRespaldo = baseUrlRespaldo;
        this.phoneNumberIdRespaldo = phoneNumberIdRespaldo;
        this.accessTokenRespaldo = accessTokenRespaldo;
    }

    private record Credenciales(String baseUrl, String phoneNumberId, String accessToken) {
    }

    /** Resuelve la credencial activa de la gestión de claves (auth-service), cacheada
     * CACHE_TTL_SEGUNDOS para no golpear auth-service en cada envío. Nunca lanza -- si
     * auth-service no responde o no hay ninguna credencial activa, cae de regreso a la
     * configuración de respaldo (application.properties). */
    private Credenciales resolverCredenciales() {
        Instant ahora = Instant.now();
        if (credencialesCacheadas != null && cacheadasEn != null
                && ahora.isBefore(cacheadasEn.plusSeconds(CACHE_TTL_SEGUNDOS))) {
            return credencialesCacheadas;
        }
        try {
            AuthClient.WhatsappCredencialesInfo activa = authClient.obtenerCredencialesWhatsappActivas();
            if (activa != null && activa.getAccessToken() != null && !activa.getAccessToken().isBlank()) {
                credencialesCacheadas = new Credenciales(activa.getBaseUrl(), activa.getPhoneNumberId(), activa.getAccessToken());
                cacheadasEn = ahora;
                return credencialesCacheadas;
            }
        } catch (Exception e) {
            log.warn("No se pudo resolver la credencial activa de WhatsApp desde auth-service, usando configuración de respaldo: {}", e.getMessage());
        }
        return new Credenciales(baseUrlRespaldo, phoneNumberIdRespaldo, accessTokenRespaldo);
    }

    /**
     * Envia un mensaje de plantilla aprobada. `parametros` llena, en orden, las variables {{1}},
     * {{2}}... del cuerpo de la plantilla (todas de tipo texto).
     */
    public void enviarPlantilla(String telefonoDestino, String nombrePlantilla, String idiomaCodigo, List<String> parametros) {
        enviarPlantilla(telefonoDestino, nombrePlantilla, idiomaCodigo, parametros, null);
    }

    /**
     * Igual que {@link #enviarPlantilla(String, String, String, List)} pero para plantillas que
     * ademas tienen un boton tipo URL con sufijo dinamico (ej. "https://fnconcretos.app/rastreo/{{1}}").
     * `parametroBoton` llena esa variable del boton (index 0, unico boton de la plantilla).
     */
    public void enviarPlantilla(String telefonoDestino, String nombrePlantilla, String idiomaCodigo,
                                 List<String> parametros, String parametroBoton) {
        Credenciales credenciales = resolverCredenciales();
        if (credenciales.phoneNumberId() == null || credenciales.phoneNumberId().isBlank()
                || credenciales.accessToken() == null || credenciales.accessToken().isBlank()) {
            throw new IllegalStateException("WhatsApp no esta configurado -- agrega y activa una credencial en Administración / Dirección → WhatsApp Business");
        }

        List<Map<String, Object>> componentes = new ArrayList<>();
        if (parametros != null && !parametros.isEmpty()) {
            List<Map<String, Object>> valores = new ArrayList<>();
            for (String p : parametros) {
                valores.add(Map.of("type", "text", "text", p == null ? "" : p));
            }
            componentes.add(Map.of("type", "body", "parameters", valores));
        }
        if (parametroBoton != null && !parametroBoton.isBlank()) {
            Map<String, Object> boton = new HashMap<>();
            boton.put("type", "button");
            boton.put("sub_type", "url");
            boton.put("index", "0");
            boton.put("parameters", List.of(Map.of("type", "text", "text", parametroBoton)));
            componentes.add(boton);
        }

        Map<String, Object> template = new HashMap<>();
        template.put("name", nombrePlantilla);
        template.put("language", Map.of("code", idiomaCodigo));
        if (!componentes.isEmpty()) {
            template.put("components", componentes);
        }

        Map<String, Object> body = new HashMap<>();
        body.put("messaging_product", "whatsapp");
        body.put("to", normalizarTelefonoMx(telefonoDestino));
        body.put("type", "template");
        body.put("template", template);

        try {
            RestClient.builder().baseUrl(credenciales.baseUrl()).build()
                    .post()
                    .uri("/{phoneNumberId}/messages", credenciales.phoneNumberId())
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + credenciales.accessToken())
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(body)
                    .retrieve()
                    .toBodilessEntity();
        } catch (RestClientResponseException e) {
            String mensaje = extraerMensajeMeta(e.getResponseBodyAsString());
            log.warn("WhatsApp rechazo el envio a {} (plantilla {}): {}", telefonoDestino, nombrePlantilla, mensaje);
            throw new EstadoInvalidoException("No se pudo enviar el WhatsApp: " + mensaje);
        }
    }

    /**
     * Igual que {@link #enviarPlantilla(String, String, String, List, String)} pero para envios a
     * multiples destinatarios (cliente + contactos) -- nunca lanza: si falla (sin telefono, Meta
     * rechaza, credenciales no configuradas), el error queda en el resultado para que los demas
     * destinatarios de la lista se sigan intentando en vez de abortar toda la solicitud.
     */
    public WhatsAppDestinatarioResultado enviarPlantillaSeguro(Long contactoId, String telefono, String nombrePlantilla,
                                                                 String idiomaCodigo, List<String> parametros, String parametroBoton) {
        if (telefono == null || telefono.isBlank()) {
            return WhatsAppDestinatarioResultado.builder()
                    .contactoId(contactoId).telefono(telefono).enviado(false)
                    .error("Sin telefono registrado").build();
        }
        try {
            enviarPlantilla(telefono, nombrePlantilla, idiomaCodigo, parametros, parametroBoton);
            return WhatsAppDestinatarioResultado.builder().contactoId(contactoId).telefono(telefono).enviado(true).build();
        } catch (Exception e) {
            return WhatsAppDestinatarioResultado.builder()
                    .contactoId(contactoId).telefono(telefono).enviado(false)
                    .error(e.getMessage()).build();
        }
    }

    /** Los errores de Meta vienen anidados como {"error":{"message":"...","error_data":{"details":"..."}}} —
     * "details" suele traer la explicacion mas clara para el usuario final. */
    private String extraerMensajeMeta(String body) {
        try {
            JsonNode root = objectMapper.readTree(body);
            JsonNode error = root.path("error");
            String details = error.path("error_data").path("details").asText(null);
            if (details != null && !details.isBlank()) return details;
            String message = error.path("message").asText(null);
            return message != null ? message : body;
        } catch (Exception parseError) {
            return body;
        }
    }

    /**
     * Deja solo digitos y, si quedan 10 (numero mexicano capturado sin lada de pais), antepone 52 —
     * confirmado en vivo (2026-09-15) que la API acepta este formato sin el "1" extra que WhatsApp
     * historicamente pedia para moviles de Mexico.
     */
    private String normalizarTelefonoMx(String telefono) {
        String digitos = telefono.replaceAll("\\D", "");
        if (digitos.length() == 10) {
            return "52" + digitos;
        }
        return digitos;
    }
}
