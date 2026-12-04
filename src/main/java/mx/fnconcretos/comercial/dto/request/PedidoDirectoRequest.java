package mx.fnconcretos.comercial.dto.request;

import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;

/**
 * Pedido sin pasar por una cotizacion previa (pedido explicito del usuario, 2026-12-01). Dos
 * modos, segun venga o no cotizacionId -- ver CotizacionService.crearPedidoDirecto:
 * - cotizacionId presente: se ignoran clienteId/obraId/plantaId/lineas/requiereFactura/asesorId
 *   de aqui, se delega a convertirAPedido (toma cliente/obra/planta/lineas/precios de ESA
 *   cotizacion, igual que convertir desde su ficha).
 * - cotizacionId ausente: pedido 100% manual -- clienteId/plantaId/lineas son obligatorios, el
 *   precioUnitario de cada linea se captura a mano (sin el motor de margen/flete automatico que
 *   si tiene Cotizacion).
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class PedidoDirectoRequest {

    /** Opcional -- si se manda, el resto de los campos de abajo (salvo fechaProgramada/
     * condicionPago/diasCredito) se ignoran y se toman de esta cotizacion. */
    private Long cotizacionId;

    /** Obligatorio solo si cotizacionId es null. */
    private Long clienteId;

    private Long obraId;

    /** Obligatorio solo si cotizacionId es null. */
    private Long plantaId;

    /** directo, bomba, olla -- default "directo" si se omite. */
    private String tipoServicio;

    @NotNull(message = "fechaProgramada es obligatoria")
    private LocalDate fechaProgramada;

    private LocalTime horarioEntrega;

    private Long elementoConstructivoId;

    /** liquidado, anticipo, credito, liquidar_obra */
    @NotNull(message = "condicionPago es obligatoria")
    private String condicionPago;

    private Integer diasCredito;

    /** Solo aplica si cotizacionId es null -- si es true, se calcula IVA con la tarifa de la planta. */
    private Boolean requiereFactura;

    /** Solo aplica si cotizacionId es null; se ignora si el usuario autenticado es Asesor Comercial
     * (la cotizacion/pedido siempre queda a su propio nombre, igual que CotizacionService.crear). */
    private Long asesorId;

    /** Obligatorio (al menos 1) solo si cotizacionId es null. */
    @Valid
    private List<LineaDirectaRequest> lineas;

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    public static class LineaDirectaRequest {

        /** producto (default), bombeo, flete_vacio, vacio_bombeo, servicio_adicional, otro. */
        private String tipoLinea;

        /** Obligatorio solo si tipoLinea=producto. */
        private Long productoId;

        /** Obligatorio solo si tipoLinea=bombeo. */
        private Long servicioBombeoId;

        /** Obligatorio solo si tipoLinea=servicio_adicional. */
        private Long servicioAdicionalId;

        @NotNull(message = "volumenM3 es obligatorio")
        @DecimalMin(value = "0.0", inclusive = false, message = "El volumen debe ser mayor a 0")
        private BigDecimal volumenM3;

        /** Precio final ya decidido para esta linea -- no hay margen/descuento que aplicar encima,
         * a diferencia de Cotizacion. */
        @NotNull(message = "precioUnitario es obligatorio")
        @DecimalMin(value = "0.0", message = "El precio unitario no puede ser negativo")
        private BigDecimal precioUnitario;

        private String descripcion;
    }
}
