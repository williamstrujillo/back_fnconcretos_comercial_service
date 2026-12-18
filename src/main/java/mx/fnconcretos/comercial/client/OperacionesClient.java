package mx.fnconcretos.comercial.client;

import lombok.Data;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpHeaders;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import java.util.List;

/**
 * Cliente hacia operaciones-service para obtener/crear el token publico de
 * rastreo de un pedido (ver /rastreo/:token en el frontend). Se usa el
 * bearerToken del usuario que dispara la autorizacion — el endpoint de
 * operaciones-service exige auth de empleado, no es publico.
 */
@Component
public class OperacionesClient {

    private final RestClient restClient;

    public OperacionesClient(@Value("${operaciones-service.base-url}") String operacionesServiceBaseUrl) {
        this.restClient = RestClient.builder()
                .baseUrl(operacionesServiceBaseUrl)
                .build();
    }

    /** bearerToken debe incluir el prefijo "Bearer ". */
    public String obtenerOCrearTokenSeguimiento(Long pedidoId, String bearerToken) {
        TokenSeguimientoResponse respuesta = restClient.post()
                .uri("/remisiones/pedido/{pedidoId}/token-seguimiento", pedidoId)
                .header(HttpHeaders.AUTHORIZATION, bearerToken)
                .retrieve()
                .body(TokenSeguimientoResponse.class);
        return respuesta != null ? respuesta.getToken() : null;
    }

    /** true si el pedido ya tiene AL MENOS una remision generada en operaciones-service que no este
     * cancelada ni con_incidencia. Una remision cancelada nunca comprometio de verdad un
     * camion/receta de planta (ver RemisionService.cancelar en operaciones-service, que revierte
     * inventario y el volumen entregado), asi que no cuenta para bloquear la cancelacion del pedido
     * -- pedido explicito del usuario (2026-12-17), tras un caso real con 2 remisiones, ambas
     * canceladas, donde el pedido no se dejaba cancelar. Una remision con_incidencia tampoco cuenta
     * (2026-12-18): nunca se entrego de verdad al cliente -- en operaciones-service ese estatus es
     * terminal (no se puede cancelar ni revertir desde ahi si ya habia llegado a "entregado" antes
     * del incidente), asi que exigir cancelarla primero dejaria el pedido sin forma de cerrarse.
     * Usado por PedidoService.cancelar. */
    public boolean tieneRemisiones(Long pedidoId, String bearerToken) {
        List<RemisionMinima> remisiones = restClient.get()
                .uri("/remisiones?pedidoId={pedidoId}", pedidoId)
                .header(HttpHeaders.AUTHORIZATION, bearerToken)
                .retrieve()
                .body(new ParameterizedTypeReference<List<RemisionMinima>>() {
                });
        return remisiones != null && remisiones.stream()
                .anyMatch(r -> !"cancelada".equals(r.getEstatus()) && !"con_incidencia".equals(r.getEstatus()));
    }

    @Data
    public static class TokenSeguimientoResponse {
        private Long pedidoId;
        private String token;
    }

    @Data
    public static class RemisionMinima {
        private Long id;
        private String estatus;
    }
}
