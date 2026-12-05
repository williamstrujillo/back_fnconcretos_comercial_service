package mx.fnconcretos.comercial.dto.request;

import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;

@Data
@NoArgsConstructor
@AllArgsConstructor
public class CorregirMargenCotizacionRequest {

    @NotNull(message = "nuevoPorcentajeDescuento es obligatorio")
    @DecimalMax(value = "99.99", message = "El margen no puede ser mayor o igual a 100%")
    private BigDecimal nuevoPorcentajeDescuento;

    @Size(max = 250, message = "El motivo no puede exceder 250 caracteres")
    private String motivo;
}
