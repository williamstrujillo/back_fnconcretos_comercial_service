package mx.fnconcretos.comercial.dto.request;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalTime;

@Data
@NoArgsConstructor
@AllArgsConstructor
public class PedidoUpdateRequest {
    private LocalDate fechaProgramada;
    private BigDecimal volumenSolicitadoM3;
    private String condicionPago;
    private Integer diasCredito;

    /** Hora solicitada por el cliente para la entrega -- editable tambien ya autorizado/programado/
     * parcial (ver PedidoService.actualizar), no solo mientras esta pendiente de autorizacion. */
    private LocalTime horarioEntrega;

    /** Elemento constructivo (losa, piso, muro, etc.) en catalogo-service. */
    private Long elementoConstructivoId;
}
