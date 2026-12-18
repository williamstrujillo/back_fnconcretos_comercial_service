package mx.fnconcretos.comercial.service;

import mx.fnconcretos.comercial.client.AuthClient;
import mx.fnconcretos.comercial.client.CatalogoClient;
import mx.fnconcretos.comercial.client.FinanzasClient;
import mx.fnconcretos.comercial.client.NotificacionClient;
import mx.fnconcretos.comercial.client.OperacionesClient;
import mx.fnconcretos.comercial.client.WhatsAppClient;
import mx.fnconcretos.comercial.dto.request.CancelarPedidoRequest;
import mx.fnconcretos.comercial.dto.request.RegistrarEntregaRequest;
import mx.fnconcretos.comercial.dto.response.PedidoResponse;
import mx.fnconcretos.comercial.entity.Cliente;
import mx.fnconcretos.comercial.entity.Pedido;
import mx.fnconcretos.comercial.entity.PedidoDetalle;
import mx.fnconcretos.comercial.exception.EstadoInvalidoException;
import mx.fnconcretos.comercial.repository.AsesorComercialRepository;
import mx.fnconcretos.comercial.repository.ObraRepository;
import mx.fnconcretos.comercial.repository.PedidoAutorizacionRepository;
import mx.fnconcretos.comercial.repository.PedidoDetalleRepository;
import mx.fnconcretos.comercial.repository.PedidoRepository;
import mx.fnconcretos.comercial.security.JwtPrincipal;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;

/** Cubre el fix del 2026-12-17: cancelar una remision que ya estaba "entregado" dejaba el pedido
 * con mas volumen entregado del real -- revertirEntrega() resta ese volumen y regresa
 * estatusGeneral de "completo" a "parcial" si hiciera falta, simetrico de registrarEntrega(). */
@ExtendWith(MockitoExtension.class)
class PedidoServiceTest {

    @Mock private PedidoRepository pedidoRepository;
    @Mock private PedidoDetalleRepository pedidoDetalleRepository;
    @Mock private PedidoAutorizacionRepository autorizacionRepository;
    @Mock private NotificacionClient notificacionClient;
    @Mock private AuthClient authClient;
    @Mock private WhatsAppClient whatsAppClient;
    @Mock private OperacionesClient operacionesClient;
    @Mock private FinanzasClient finanzasClient;
    @Mock private BitacoraService bitacoraService;
    @Mock private AsesorComercialRepository asesorRepository;
    @Mock private ObraRepository obraRepository;
    @Mock private CatalogoClient catalogoClient;

    @InjectMocks
    private PedidoService service;

    private Cliente cliente() {
        return Cliente.builder().id(1L).nombre("Cliente de prueba").telefono("9610000000").build();
    }

    private Pedido pedidoConEstatus(String estatusGeneral, BigDecimal solicitado, BigDecimal entregado) {
        return Pedido.builder()
                .id(72L)
                .folio("PED-20261207-0067")
                .cliente(cliente())
                .volumenSolicitadoM3(solicitado)
                .volumenEntregadoM3(entregado)
                .volumenPendienteM3(solicitado.subtract(entregado))
                .estatusGeneral(estatusGeneral)
                .build();
    }

    private PedidoDetalle lineaProducto(Long id, BigDecimal solicitado, BigDecimal entregado) {
        return PedidoDetalle.builder()
                .id(id)
                .tipoLinea("producto")
                .volumenSolicitadoM3(solicitado)
                .volumenEntregadoM3(entregado)
                .volumenPendienteM3(solicitado.subtract(entregado))
                .build();
    }

    private RegistrarEntregaRequest request(BigDecimal metros, Long remisionId, Long detalleId) {
        RegistrarEntregaRequest r = new RegistrarEntregaRequest();
        r.setMetrosEntregados(metros);
        r.setRemisionId(remisionId);
        r.setPedidoDetalleId(detalleId);
        return r;
    }

    @Test
    void cancelar_sinRemisionesActivas_ok() {
        Pedido pedido = pedidoConEstatus("parcial", new BigDecimal("12.00"), new BigDecimal("0.00"));
        when(pedidoRepository.findById(72L)).thenReturn(Optional.of(pedido));
        when(pedidoRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));
        when(pedidoDetalleRepository.findByPedidoId(72L)).thenReturn(List.of());
        when(operacionesClient.tieneRemisiones(anyLong(), anyString())).thenReturn(false);

        CancelarPedidoRequest request = new CancelarPedidoRequest();
        request.setMotivo("El cliente ya no lo necesita");
        JwtPrincipal principal = new JwtPrincipal(1L, "jlopez", null, null, List.of());

        PedidoResponse response = service.cancelar(72L, request, principal, "token");

        assertThat(response.getEstatusGeneral()).isEqualTo("cancelado");
    }

    @Test
    void cancelar_conRemisionActiva_rechazaConEstadoInvalido() {
        Pedido pedido = pedidoConEstatus("parcial", new BigDecimal("12.00"), new BigDecimal("0.00"));
        when(pedidoRepository.findById(72L)).thenReturn(Optional.of(pedido));
        when(operacionesClient.tieneRemisiones(anyLong(), anyString())).thenReturn(true);

        CancelarPedidoRequest request = new CancelarPedidoRequest();
        JwtPrincipal principal = new JwtPrincipal(1L, "jlopez", null, null, List.of());

        assertThatThrownBy(() -> service.cancelar(72L, request, principal, "token")).isInstanceOf(EstadoInvalidoException.class);
    }

    @Test
    void recalcularTotales_preservaTasaDeIvaYCorrigeLaLineaDeIvaDesfasada() {
        // Caso real (2026-12-18): la linea de producto ya se habia corregido a 7 m3 ($14,459.20),
        // pero el header y la linea de IVA seguian reflejando un volumen historico mucho mayor
        // (94 m3), ambos en la misma proporcion 16% -- preservar la TASA (no el monto crudo de la
        // linea de IVA) corrige los dos a la vez.
        Pedido pedido = pedidoConEstatus("parcial", new BigDecimal("12.00"), new BigDecimal("0.00"));
        pedido.setSubtotal(new BigDecimal("194166.40"));
        pedido.setIva(new BigDecimal("31066.62"));
        pedido.setTotal(new BigDecimal("225233.02"));

        PedidoDetalle lineaProducto = lineaProducto(17L, new BigDecimal("7.00"), new BigDecimal("0.00"));
        lineaProducto.setPrecioTotal(new BigDecimal("14459.20"));
        PedidoDetalle lineaIva = PedidoDetalle.builder()
                .id(351L)
                .tipoLinea("otro")
                .descripcion("IVA (16.00%)")
                .volumenSolicitadoM3(BigDecimal.ZERO)
                .volumenEntregadoM3(BigDecimal.ZERO)
                .precioTotal(new BigDecimal("31066.62"))
                .build();

        when(pedidoRepository.findById(72L)).thenReturn(Optional.of(pedido));
        when(pedidoDetalleRepository.findByPedidoId(72L)).thenReturn(List.of(lineaProducto, lineaIva));
        when(pedidoRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));
        when(pedidoDetalleRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));

        JwtPrincipal principal = new JwtPrincipal(1L, "jlopez", null, null, List.of());
        PedidoResponse response = service.recalcularTotales(72L, principal);

        assertThat(response.getSubtotal()).isEqualByComparingTo("14459.20");
        assertThat(response.getIva()).isEqualByComparingTo("2313.47");
        assertThat(response.getTotal()).isEqualByComparingTo("16772.67");
        assertThat(lineaIva.getPrecioTotal()).isEqualByComparingTo("2313.47");
    }

    @Test
    void revertirEntrega_pedidoCompleto_restaVolumenYRegresaAParcial() {
        Pedido pedido = pedidoConEstatus("completo", new BigDecimal("68.00"), new BigDecimal("68.00"));
        PedidoDetalle linea = lineaProducto(139L, new BigDecimal("68.00"), new BigDecimal("68.00"));
        when(pedidoRepository.findById(72L)).thenReturn(Optional.of(pedido));
        when(pedidoDetalleRepository.findByPedidoId(72L)).thenReturn(List.of(linea));
        when(pedidoRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));

        PedidoResponse response = service.revertirEntrega(72L, request(new BigDecimal("7.00"), 403L, 139L), "token");

        assertThat(linea.getVolumenEntregadoM3()).isEqualByComparingTo("61.00");
        assertThat(response.getVolumenEntregadoM3()).isEqualByComparingTo("61.00");
        assertThat(response.getEstatusGeneral()).isEqualTo("parcial");
    }

    @Test
    void revertirEntrega_nuncaBajaDeCero() {
        Pedido pedido = pedidoConEstatus("parcial", new BigDecimal("12.00"), new BigDecimal("5.00"));
        PedidoDetalle linea = lineaProducto(42L, new BigDecimal("12.00"), new BigDecimal("5.00"));
        when(pedidoRepository.findById(72L)).thenReturn(Optional.of(pedido));
        when(pedidoDetalleRepository.findByPedidoId(72L)).thenReturn(List.of(linea));
        when(pedidoRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));

        service.revertirEntrega(72L, request(new BigDecimal("8.00"), 17L, 42L), "token");

        assertThat(linea.getVolumenEntregadoM3()).isEqualByComparingTo("0.00");
    }

    @Test
    void revertirEntrega_pedidoCancelado_rechazaConEstadoInvalido() {
        Pedido pedido = pedidoConEstatus("cancelado", new BigDecimal("12.00"), new BigDecimal("12.00"));
        when(pedidoRepository.findById(72L)).thenReturn(Optional.of(pedido));

        assertThatThrownBy(() -> service.revertirEntrega(72L, request(new BigDecimal("6.00"), 17L, 42L), "token"))
                .isInstanceOf(EstadoInvalidoException.class);
    }

    @Test
    void revertirEntrega_pedidoParcialSigueParcial() {
        Pedido pedido = pedidoConEstatus("parcial", new BigDecimal("30.00"), new BigDecimal("20.00"));
        PedidoDetalle linea = lineaProducto(50L, new BigDecimal("30.00"), new BigDecimal("20.00"));
        when(pedidoRepository.findById(72L)).thenReturn(Optional.of(pedido));
        when(pedidoDetalleRepository.findByPedidoId(72L)).thenReturn(List.of(linea));
        when(pedidoRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));

        PedidoResponse response = service.revertirEntrega(72L, request(new BigDecimal("5.00"), 17L, 50L), "token");

        assertThat(response.getEstatusGeneral()).isEqualTo("parcial");
        assertThat(response.getVolumenEntregadoM3()).isEqualByComparingTo("15.00");
    }
}
