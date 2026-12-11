package mx.fnconcretos.comercial.dto.request;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDate;

/** fechaProgramada/condicionPago ya NO son obligatorias -- pedido explicito del usuario
 * (2026-12-10): "que confirme fecha programada, condición de pago, pero solo como informativo
 * para el pedido". Pedido.fechaProgramada es nullable de verdad; Pedido.condicionPago cae en su
 * default "liquidado" si se omite (ver CotizacionService.convertirAPedido). */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class ConvertirPedidoRequest {

    private LocalDate fechaProgramada;

    /** liquidado, anticipo, credito, liquidar_obra -- opcional, default "liquidado" si se omite. */
    private String condicionPago;

    private Integer diasCredito;
}
