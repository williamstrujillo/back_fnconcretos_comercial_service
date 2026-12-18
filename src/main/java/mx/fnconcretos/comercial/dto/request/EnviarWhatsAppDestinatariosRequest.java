package mx.fnconcretos.comercial.dto.request;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

@Data
@NoArgsConstructor
@AllArgsConstructor
public class EnviarWhatsAppDestinatariosRequest {

    private boolean incluirCliente;

    /** IDs de ContactoCliente a notificar ademas (o en lugar) del cliente -- deben pertenecer al
     * mismo cliente del recurso que se esta enviando (cotizacion/pedido), si no 400. */
    private List<Long> contactoIds;
}
