package mx.fnconcretos.comercial.dto.request;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * Cancelar un pedido -- pedido explicito del usuario (2026-12-02): rol Ventas necesita poder
 * cancelar un pedido propio sin pedirselo a Direccion, pero SOLO mientras no tenga ninguna remision
 * ACTIVA generada (ver PedidoService.cancelar) -- una remision cancelada no cuenta, nunca
 * comprometio de verdad un camion/receta de planta.
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class CancelarPedidoRequest {

    /** Opcional, para que quede registrado en la bitacora del pedido. */
    private String motivo;
}
