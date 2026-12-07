package mx.fnconcretos.comercial.dto.request;

import jakarta.validation.constraints.NotNull;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * Agregar o quitar el IVA de un pedido ya creado -- pedido explícito del usuario (2026-12-07): "el
 * IVA si es posible, que tenga su opción de agregar IVA o quitar IVA". Casos reales: el pedido se
 * armó sin factura y el cliente la pide después, o al revés. `aplicarIva=true` agrega la línea
 * sintética de IVA (tasa vigente de la planta) si todavía no existe; `false` la quita. Permitido en
 * cualquier estatus salvo cancelado/completo (ver PedidoService.cambiarIva) -- a diferencia de
 * volumenSolicitadoM3/condicionPago (bloqueados fuera de "pendiente de autorización"), cambiar el
 * IVA es una corrección fiscal que puede necesitarse ya autorizado el pedido, por eso requiere su
 * propio permiso (pedidos.ajustar_iva) en vez de la validación general de PUT /pedidos/{id}.
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class CambiarIvaPedidoRequest {

    @NotNull(message = "aplicarIva es obligatorio")
    private Boolean aplicarIva;
}
