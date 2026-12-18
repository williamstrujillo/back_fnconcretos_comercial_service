package mx.fnconcretos.comercial.dto.response;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class WhatsAppDestinatarioResultado {

    /** null = el cliente (no un ContactoCliente). */
    private Long contactoId;
    private String telefono;
    private boolean enviado;
    private String error;
}
