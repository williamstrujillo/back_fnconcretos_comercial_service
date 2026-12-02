package mx.fnconcretos.comercial.dto.request;

import jakarta.validation.constraints.NotNull;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * Reasignar la planta que surte el pedido -- pedido explícito del usuario (2026-12-02), desde la
 * edición de "Previa de programación" (ventas necesitaba poder mover un pedido de planta sin tener
 * que pedírselo a Dirección). Solo permitido mientras el pedido no tenga nada entregado
 * (Pedido.volumenEntregadoM3 == 0) -- mismo criterio que CambiarProductoPedidoRequest: una vez que
 * salió la primera remisión (que ya reservó inventario/receta de la planta original), cambiar de
 * planta queda fuera de alcance.
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class CambiarPlantaPedidoRequest {

    @NotNull(message = "nuevaPlantaId es obligatoria")
    private Long nuevaPlantaId;
}
