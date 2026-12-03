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

    /** true si el pedido ya tiene AL MENOS una remision generada en operaciones-service, sin importar
     * su estatus (incluye "cancelada" -- una vez que se genero una remision ya hubo un camion/receta
     * comprometidos, aunque despues se haya cancelado por error). Usado por PedidoService.cancelar
     * para bloquear la cancelacion de un pedido que ya tuvo remisiones. */
    public boolean tieneRemisiones(Long pedidoId, String bearerToken) {
        List<RemisionMinima> remisiones = restClient.get()
                .uri("/remisiones?pedidoId={pedidoId}", pedidoId)
                .header(HttpHeaders.AUTHORIZATION, bearerToken)
                .retrieve()
                .body(new ParameterizedTypeReference<List<RemisionMinima>>() {
                });
        return remisiones != null && !remisiones.isEmpty();
    }

    @Data
    public static class TokenSeguimientoResponse {
        private Long pedidoId;
        private String token;
    }

    @Data
    public static class RemisionMinima {
        private Long id;
    }
}
