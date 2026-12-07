package mx.fnconcretos.comercial.dto.request;

import jakarta.validation.constraints.NotNull;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * Reasignar la obra de entrega del pedido -- pedido explícito del usuario (2026-12-07). Mismo
 * criterio que CambiarPlantaPedidoRequest: solo permitido mientras el pedido no tenga nada
 * entregado (Pedido.volumenEntregadoM3 == 0), para no mover el destino de algo que operaciones ya
 * empezó a surtir con la dirección anterior.
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class CambiarObraPedidoRequest {

    @NotNull(message = "nuevaObraId es obligatoria")
    private Long nuevaObraId;
}
