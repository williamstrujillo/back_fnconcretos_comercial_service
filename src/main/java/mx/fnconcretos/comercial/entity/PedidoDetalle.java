package mx.fnconcretos.comercial.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;

@Entity
@Table(name = "pedido_detalle")
@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class PedidoDetalle {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "pedido_id", nullable = false)
    private Pedido pedido;

    /** Producto en catalogo-service; solo aplica cuando tipoLinea=producto */
    @Column(name = "producto_id")
    private Long productoId;

    /** Servicio de bombeo en catalogo-service; solo aplica cuando tipoLinea=bombeo */
    @Column(name = "servicio_bombeo_id")
    private Long servicioBombeoId;

    /** Servicio adicional (catalogo-service, tabla servicios_adicionales) -- flete, mano de obra,
     * etc.; solo aplica cuando tipoLinea=servicio_adicional. */
    @Column(name = "servicio_adicional_id")
    private Long servicioAdicionalId;

    /** producto, bombeo, flete_vacio, vacio_bombeo, servicio_adicional, otro */
    @Column(name = "tipo_linea", nullable = false, length = 20)
    @Builder.Default
    private String tipoLinea = "producto";

    @Column(name = "volumen_solicitado_m3", nullable = false, precision = 10, scale = 2)
    private BigDecimal volumenSolicitadoM3;

    @Column(name = "volumen_entregado_m3", nullable = false, precision = 10, scale = 2)
    @Builder.Default
    private BigDecimal volumenEntregadoM3 = BigDecimal.ZERO;

    @Column(name = "volumen_pendiente_m3", nullable = false, precision = 10, scale = 2)
    @Builder.Default
    private BigDecimal volumenPendienteM3 = BigDecimal.ZERO;

    /** Copiado de CotizacionDetalle.precioUnitarioBase al convertir. */
    @Column(name = "precio_unitario_base", nullable = false, precision = 14, scale = 2)
    @Builder.Default
    private BigDecimal precioUnitarioBase = BigDecimal.ZERO;

    @Column(name = "precio_unitario", nullable = false, precision = 14, scale = 2)
    @Builder.Default
    private BigDecimal precioUnitario = BigDecimal.ZERO;

    @Column(name = "precio_total", nullable = false, precision = 14, scale = 2)
    @Builder.Default
    private BigDecimal precioTotal = BigDecimal.ZERO;

    /** etiqueta libre para lineas que no son producto, ej. "Bombeo", "Minimo de vacio" */
    @Column(name = "descripcion", length = 120)
    private String descripcion;
}
