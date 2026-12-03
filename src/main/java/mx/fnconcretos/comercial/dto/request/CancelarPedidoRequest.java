package mx.fnconcretos.comercial.dto.request;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * Cancelar un pedido -- pedido explicito del usuario (2026-12-02): rol Ventas necesita poder
 * cancelar un pedido propio sin pedirselo a Direccion, pero SOLO mientras no tenga ninguna remision
 * generada (ver PedidoService.cancelar) -- una vez que operaciones-service ya genero una remision
 * (aunque no haya entregado nada todavia), cancelar queda fuera de alcance: ya hay un camion/receta
 * comprometidos.
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class CancelarPedidoRequest {

    /** Opcional, para que quede registrado en la bitacora del pedido. */
    private String motivo;
}
