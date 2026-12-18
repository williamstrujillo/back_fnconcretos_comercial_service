package mx.fnconcretos.comercial.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import mx.fnconcretos.comercial.client.AuthClient;
import mx.fnconcretos.comercial.client.CatalogoClient;
import mx.fnconcretos.comercial.client.FinanzasClient;
import mx.fnconcretos.comercial.client.NotificacionClient;
import mx.fnconcretos.comercial.client.OperacionesClient;
import mx.fnconcretos.comercial.client.WhatsAppClient;
import mx.fnconcretos.comercial.dto.request.AjustarVolumenPedidoRequest;
import mx.fnconcretos.comercial.dto.request.CambiarIvaPedidoRequest;
import mx.fnconcretos.comercial.dto.request.CambiarObraPedidoRequest;
import mx.fnconcretos.comercial.dto.request.CambiarPlantaPedidoRequest;
import mx.fnconcretos.comercial.dto.request.CambiarProductoPedidoRequest;
import mx.fnconcretos.comercial.dto.request.CancelarPedidoRequest;
import mx.fnconcretos.comercial.dto.request.EnviarWhatsAppDestinatariosRequest;
import mx.fnconcretos.comercial.dto.request.PedidoUpdateRequest;
import mx.fnconcretos.comercial.dto.request.RegistrarEntregaRequest;
import mx.fnconcretos.comercial.dto.response.AutorizacionResponse;
import mx.fnconcretos.comercial.dto.response.AvancePedidoResponse;
import mx.fnconcretos.comercial.dto.response.PedidoItemResponse;
import mx.fnconcretos.comercial.dto.response.PedidoResponse;
import mx.fnconcretos.comercial.dto.response.WhatsAppDestinatarioResultado;
import mx.fnconcretos.comercial.dto.response.WhatsAppEnvioDestinatariosResponse;
import mx.fnconcretos.comercial.dto.response.WhatsAppEnvioResponse;
import mx.fnconcretos.comercial.entity.Cliente;
import mx.fnconcretos.comercial.entity.ContactoCliente;
import mx.fnconcretos.comercial.entity.Obra;
import mx.fnconcretos.comercial.entity.Pedido;
import mx.fnconcretos.comercial.entity.PedidoAutorizacion;
import mx.fnconcretos.comercial.entity.PedidoDetalle;
import mx.fnconcretos.comercial.exception.EstadoInvalidoException;
import mx.fnconcretos.comercial.exception.ResourceNotFoundException;
import mx.fnconcretos.comercial.entity.AsesorComercial;
import mx.fnconcretos.comercial.repository.AsesorComercialRepository;
import mx.fnconcretos.comercial.repository.ContactoClienteRepository;
import mx.fnconcretos.comercial.repository.ObraRepository;
import mx.fnconcretos.comercial.repository.PedidoAutorizacionRepository;
import mx.fnconcretos.comercial.repository.PedidoDetalleRepository;
import mx.fnconcretos.comercial.repository.PedidoRepository;
import mx.fnconcretos.comercial.security.JwtPrincipal;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

@Slf4j
@Service
@RequiredArgsConstructor
public class PedidoService {

    private static final List<String> ESTATUS_PERMITEN_ENTREGA = List.of("autorizado", "programado", "parcial");

    /** Dias antes del vencimiento del credito en que se dispara el primer (y unico) aviso. */
    private static final int DIAS_AVISO_VENCIMIENTO_CREDITO = 3;
    private static final String ROL_DIRECCION = "Direccion";

    private final PedidoRepository pedidoRepository;
    private final PedidoDetalleRepository pedidoDetalleRepository;
    private final PedidoAutorizacionRepository autorizacionRepository;
    private final NotificacionClient notificacionClient;
    private final AuthClient authClient;
    private final WhatsAppClient whatsAppClient;
    private final OperacionesClient operacionesClient;
    private final FinanzasClient finanzasClient;
    private final BitacoraService bitacoraService;
    private final AsesorComercialRepository asesorRepository;
    private final ObraRepository obraRepository;
    private final CatalogoClient catalogoClient;
    private final ContactoClienteRepository contactoClienteRepository;

    @Transactional(readOnly = true)
    public List<PedidoResponse> listar(Long clienteId, String estatusGeneral, String q, Long plantaId, Long asesorId, JwtPrincipal principal) {
        return listar(clienteId, estatusGeneral, q, plantaId, asesorId, null, null, null, null, principal);
    }

    public List<PedidoResponse> listar(Long clienteId, String estatusGeneral, String q, Long plantaId, Long asesorId,
                                        LocalDate desde, LocalDate hasta, String tipoServicio, Long cotizacionId, JwtPrincipal principal) {
        Specification<Pedido> spec = Specification.where(null);

        if (clienteId != null) {
            spec = spec.and((root, query, cb) -> cb.equal(root.get("cliente").get("id"), clienteId));
        }
        if (plantaId != null) {
            spec = spec.and((root, query, cb) -> cb.equal(root.get("plantaId"), plantaId));
        }
        // Un Asesor Comercial solo ve sus propios pedidos -- se ignora cualquier asesorId distinto
        // que venga en el query string (hallazgo real 2026-11-13, §comercial/finanzas: GET
        // /pedidos?clienteId= de un cliente ajeno regresaba 200 con los pedidos reales de ese
        // cliente sin filtrar por asesor en absoluto, no solo "200 []" como parecio en la prueba).
        if (esAsesorComercial(principal)) {
            Long miAsesorId = miAsesor(principal).getId();
            spec = spec.and((root, query, cb) -> cb.equal(root.get("asesor").get("id"), miAsesorId));
        } else if (asesorId != null) {
            spec = spec.and((root, query, cb) -> cb.equal(root.get("asesor").get("id"), asesorId));
        }
        if (estatusGeneral != null && !estatusGeneral.isBlank()) {
            spec = spec.and((root, query, cb) -> cb.equal(root.get("estatusGeneral"), estatusGeneral));
        }
        if (q != null && !q.isBlank()) {
            String like = "%" + q.toLowerCase() + "%";
            spec = spec.and((root, query, cb) -> cb.like(cb.lower(root.get("folio")), like));
        }
        if (desde != null) {
            spec = spec.and((root, query, cb) -> cb.greaterThanOrEqualTo(root.get("fechaProgramada"), desde));
        }
        if (hasta != null) {
            spec = spec.and((root, query, cb) -> cb.lessThanOrEqualTo(root.get("fechaProgramada"), hasta));
        }
        if (tipoServicio != null && !tipoServicio.isBlank()) {
            spec = spec.and((root, query, cb) -> cb.equal(root.get("tipoServicio"), tipoServicio));
        }
        if (cotizacionId != null) {
            spec = spec.and((root, query, cb) -> cb.equal(root.get("cotizacion").get("id"), cotizacionId));
        }

        return pedidoRepository.findAll(spec).stream().map(this::toResponse).toList();
    }

    @Transactional(readOnly = true)
    public PedidoResponse obtener(Long id) {
        return toResponse(buscarOFallar(id));
    }

    /**
     * Envia (o reenvia) por WhatsApp el link de seguimiento del pedido, via la API de WhatsApp
     * Business (plantilla aprobada "pedido_seguimiento") -- reemplaza el link manual wa.me que
     * usaba el boton "Compartir seguimiento" del frontend. Disparo manual (el asesor decide el
     * momento), a diferencia de AutorizacionService.notificarClienteConfirmacion (automatico al
     * autorizar logistica, plantilla distinta "pedido_confirmado") -- por eso aqui SI se propaga el
     * error al llamador en vez de solo loguearlo, para que el frontend le muestre al asesor si de
     * verdad se envio o no.
     */
    @Transactional
    public WhatsAppEnvioResponse enviarWhatsAppSeguimiento(Long id, String bearerToken) {
        Pedido pedido = buscarOFallar(id);
        if (pedido.getCliente() == null || pedido.getCliente().getTelefono() == null || pedido.getCliente().getTelefono().isBlank()) {
            throw new EstadoInvalidoException("El cliente no tiene telefono registrado");
        }

        String token = operacionesClient.obtenerOCrearTokenSeguimiento(id, bearerToken);
        whatsAppClient.enviarPlantilla(pedido.getCliente().getTelefono(), "pedido_seguimiento", "es_MX",
                List.of(pedido.getCliente().getNombre(), pedido.getFolio()), token);

        return WhatsAppEnvioResponse.builder().enviado(true).telefono(pedido.getCliente().getTelefono()).build();
    }

    /**
     * Igual que {@link #enviarWhatsAppSeguimiento(Long, String)} pero a varios destinatarios a la
     * vez: el cliente (incluirCliente) y/o contactos puntuales del cliente (contactoIds). Un
     * destinatario sin telefono o que Meta rechace no aborta a los demas. Pedido explicito del
     * usuario (2026-12-18).
     */
    @Transactional
    public WhatsAppEnvioDestinatariosResponse enviarWhatsAppSeguimientoDestinatarios(Long id, EnviarWhatsAppDestinatariosRequest request,
                                                                                      String bearerToken, JwtPrincipal principal) {
        if (!request.isIncluirCliente() && (request.getContactoIds() == null || request.getContactoIds().isEmpty())) {
            throw new IllegalArgumentException("Debes indicar al menos un destinatario (incluirCliente o contactoIds)");
        }
        Pedido pedido = buscarOFallar(id);
        Cliente cliente = pedido.getCliente();
        if (cliente == null) {
            throw new EstadoInvalidoException("Este pedido no tiene cliente registrado");
        }
        List<ContactoCliente> contactos = resolverContactosDestinatarios(request.getContactoIds(), cliente.getId());

        String token = operacionesClient.obtenerOCrearTokenSeguimiento(id, bearerToken);
        List<String> parametros = List.of(cliente.getNombre(), pedido.getFolio());

        List<WhatsAppDestinatarioResultado> resultados = new ArrayList<>();
        Set<String> telefonosEnviados = new HashSet<>();
        if (request.isIncluirCliente()) {
            resultados.add(enviarConDedup(null, cliente.getTelefono(), "pedido_seguimiento", parametros, token, telefonosEnviados));
        }
        for (ContactoCliente contacto : contactos) {
            resultados.add(enviarConDedup(contacto.getId(), contacto.getTelefono(), "pedido_seguimiento", parametros, token, telefonosEnviados));
        }

        bitacoraService.registrar("pedido", id, "envio",
                "Envio el seguimiento del pedido por WhatsApp a " + resultados.size() + " destinatario(s): "
                        + resultados.stream()
                                .map(r -> (r.isEnviado() ? "" : "[FALLO] ") + (r.getTelefono() != null ? r.getTelefono() : "(sin telefono)"))
                                .collect(Collectors.joining(", ")),
                principal != null ? principal.user() : null);

        return WhatsAppEnvioDestinatariosResponse.builder().resultados(resultados).build();
    }

    /** Valida que cada contactoId pertenezca al cliente del pedido -- 400 si no. */
    private List<ContactoCliente> resolverContactosDestinatarios(List<Long> contactoIds, Long clienteId) {
        if (contactoIds == null || contactoIds.isEmpty()) {
            return List.of();
        }
        List<ContactoCliente> contactos = new ArrayList<>();
        for (Long contactoId : contactoIds) {
            ContactoCliente contacto = contactoClienteRepository.findByIdAndClienteId(contactoId, clienteId)
                    .orElseThrow(() -> new IllegalArgumentException("El contacto " + contactoId + " no pertenece a este cliente"));
            contactos.add(contacto);
        }
        return contactos;
    }

    private WhatsAppDestinatarioResultado enviarConDedup(Long contactoId, String telefono, String plantilla,
            List<String> parametros, String parametroBoton, Set<String> telefonosEnviados) {
        String normalizado = telefono == null ? null : telefono.replaceAll("\\D", "");
        if (normalizado != null && !normalizado.isBlank() && !telefonosEnviados.add(normalizado)) {
            return WhatsAppDestinatarioResultado.builder().contactoId(contactoId).telefono(telefono).enviado(false)
                    .error("Numero duplicado -- ya se envio a este telefono en esta misma solicitud").build();
        }
        return whatsAppClient.enviarPlantillaSeguro(contactoId, telefono, plantilla, "es_MX", parametros, parametroBoton);
    }

    /** Estatus en los que el pedido todavia admite ajustes de logistica (fecha/horario de entrega,
     * elemento constructivo) -- ademas de mientras esta pendiente de autorizacion (que ya admite
     * todos los campos), se abre tambien ya autorizado/programado/parcial porque la entrega
     * (o lo que falta de ella) todavia no ocurrio -- pedido explicito del usuario (2026-12-05):
     * antes solo se podia editar mientras pendiente. completo/cancelado/rechazado quedan fuera
     * porque ya no hay nada que programar. */
    private static final List<String> ESTATUS_PERMITEN_EDITAR_LOGISTICA =
            List.of("pendiente_autorizacion_pago", "pendiente_autorizacion_logistica", "autorizado", "programado", "parcial");

    @Transactional
    public PedidoResponse actualizar(Long id, PedidoUpdateRequest request, JwtPrincipal principal) {
        Pedido pedido = buscarOFallar(id);
        boolean pendienteDeAutorizacion = "pendiente_autorizacion_pago".equals(pedido.getEstatusGeneral())
                || "pendiente_autorizacion_logistica".equals(pedido.getEstatusGeneral());

        if (!pendienteDeAutorizacion) {
            // Ya autorizado (o mas adelante en el flujo): solo se admiten los campos de logistica,
            // nunca volumen/condicionPago/diasCredito (eso si requeriria recalcular montos y
            // autorizaciones ya dadas).
            if (request.getVolumenSolicitadoM3() != null || request.getCondicionPago() != null || request.getDiasCredito() != null) {
                throw new EstadoInvalidoException("El pedido ya no esta pendiente de autorizacion: solo se pueden ajustar "
                        + "fechaProgramada, horarioEntrega y elementoConstructivoId");
            }
            if (!ESTATUS_PERMITEN_EDITAR_LOGISTICA.contains(pedido.getEstatusGeneral())) {
                throw new EstadoInvalidoException("No se puede editar un pedido en estatus " + pedido.getEstatusGeneral());
            }
        }

        if (request.getFechaProgramada() != null) pedido.setFechaProgramada(request.getFechaProgramada());
        if (request.getHorarioEntrega() != null) pedido.setHorarioEntrega(request.getHorarioEntrega());
        if (request.getElementoConstructivoId() != null) pedido.setElementoConstructivoId(request.getElementoConstructivoId());
        if (request.getVolumenSolicitadoM3() != null) {
            // El volumen de header es solo un espejo -- el costo real vive en la linea de producto
            // (pedido_detalle), con el precioUnitario que de verdad se guardo ahi (puede traer un
            // ajuste de margen comercial manual, distinto de la lista de precios). Sin esto, cambiar
            // el volumen aqui solo movia el numero de header: la linea (y por lo tanto el importe/
            // total a cobrar) se quedaba exactamente igual -- hallazgo del usuario, 2026-12-03.
            // Solo aplica si hay una unica linea de producto (mismo criterio que ya usa el frontend
            // para decidir si manda este campo -- ver PedidoFichaPage.jsx handleSubmit).
            List<PedidoDetalle> lineasProducto = pedidoDetalleRepository.findByPedidoId(id).stream()
                    .filter(l -> "producto".equals(l.getTipoLinea()))
                    .toList();
            if (lineasProducto.size() == 1) {
                PedidoDetalle linea = lineasProducto.get(0);
                if (request.getVolumenSolicitadoM3().compareTo(linea.getVolumenEntregadoM3()) < 0) {
                    throw new EstadoInvalidoException("El nuevo volumen (" + request.getVolumenSolicitadoM3()
                            + " m3) no puede ser menor a lo ya entregado de la linea (" + linea.getVolumenEntregadoM3() + " m3)");
                }
                BigDecimal precioTotalAnterior = linea.getPrecioTotal();
                linea.setVolumenSolicitadoM3(request.getVolumenSolicitadoM3());
                linea.setVolumenPendienteM3(request.getVolumenSolicitadoM3().subtract(linea.getVolumenEntregadoM3()));
                linea.setPrecioTotal(linea.getPrecioUnitario().multiply(request.getVolumenSolicitadoM3()).setScale(2, RoundingMode.HALF_UP));
                pedidoDetalleRepository.save(linea);

                recalcularTotalesPorDeltaSubtotal(pedido, linea.getPrecioTotal().subtract(precioTotalAnterior));
            }
            pedido.setVolumenSolicitadoM3(request.getVolumenSolicitadoM3());
            pedido.setVolumenPendienteM3(request.getVolumenSolicitadoM3().subtract(pedido.getVolumenEntregadoM3()));
        }
        if (request.getCondicionPago() != null) pedido.setCondicionPago(request.getCondicionPago());
        if (request.getDiasCredito() != null) pedido.setDiasCredito(request.getDiasCredito());

        String usuario = principal != null ? principal.user() : null;
        pedido.setActualizadoPorUsuario(usuario);
        pedido.setActualizadoEn(LocalDateTime.now());

        Pedido guardado = pedidoRepository.save(pedido);
        bitacoraService.registrar("pedido", guardado.getId(), "actualizacion",
                "Actualizo los datos del pedido", usuario);

        return toResponse(guardado);
    }

    /** Recalcula subtotal/iva/total de header (ver Pedido.subtotal) tras mover el precioTotal de
     * una linea en `deltaSubtotal`, preservando la misma tasa de iva ya aplicada (Pedido no guarda
     * el % de iva por separado, solo el monto). Si existe la linea sintetica de IVA (ver
     * CotizacionService.convertirAPedido/crearPedidoDirecto) tambien se reescribe, para que
     * montoTotal (suma de TODAS las lineas, calculado en toResponse) siga cuadrando con el total. */
    private void recalcularTotalesPorDeltaSubtotal(Pedido pedido, BigDecimal deltaSubtotal) {
        BigDecimal subtotalAnterior = pedido.getSubtotal() != null ? pedido.getSubtotal() : BigDecimal.ZERO;
        BigDecimal nuevoSubtotal = subtotalAnterior.add(deltaSubtotal);
        BigDecimal tasaIva = subtotalAnterior.signum() > 0 && pedido.getIva() != null
                ? pedido.getIva().divide(subtotalAnterior, 6, RoundingMode.HALF_UP)
                : BigDecimal.ZERO;
        BigDecimal nuevoIva = nuevoSubtotal.multiply(tasaIva).setScale(2, RoundingMode.HALF_UP);
        pedido.setSubtotal(nuevoSubtotal);
        pedido.setIva(nuevoIva);
        pedido.setTotal(nuevoSubtotal.add(nuevoIva));

        pedidoDetalleRepository.findByPedidoId(pedido.getId()).stream()
                .filter(l -> "otro".equals(l.getTipoLinea()) && l.getDescripcion() != null && l.getDescripcion().startsWith("IVA ("))
                .findFirst()
                .ifPresent(ivaLinea -> {
                    ivaLinea.setPrecioUnitarioBase(nuevoIva);
                    ivaLinea.setPrecioUnitario(nuevoIva);
                    ivaLinea.setPrecioTotal(nuevoIva);
                    pedidoDetalleRepository.save(ivaLinea);
                });
    }

    /**
     * Herramienta de correccion: recalcula subtotal/iva/total del header DESDE CERO, sumando el
     * precioTotal real de las lineas de producto/servicio actuales -- a diferencia de
     * recalcularTotalesPorDeltaSubtotal (que ajusta el header existente por una diferencia, pensado
     * para usarse junto con el cambio que la provoca), este no asume que el header de partida sea
     * confiable. Pensado originalmente para pedidos con el header desincronizado de sus lineas por
     * el bug historico de cambiarProducto (hallazgo real, 2026-12-08: cambiarProducto nunca llamaba
     * a recalcularTotalesPorDeltaSubtotal antes de ese fix).
     *
     * El IVA se recalcula preservando la TASA (iva/subtotal) ya aplicada antes de este recalculo --
     * nunca una tasa fija ni el precioTotal crudo que ya tuviera la linea de IVA -- y esa linea se
     * reescribe para que coincida. Antes esta funcion confiaba en el precioTotal ya guardado de la
     * linea de IVA; si esa linea TAMBIEN se habia desincronizado (no solo el header), el resultado
     * seguia mal. Hallazgo real, 2026-12-18: un pedido con la linea de producto ya corregida a mano
     * (via ajustarVolumen) pero la linea de IVA todavia reflejando el monto de un volumen historico
     * mucho mayor -- este recalculo por si solo no lo arreglaba. Preservar la tasa en vez del monto
     * funciona incluso en ese caso, porque la proporcion iva/subtotal (aunque ambos estuvieran mal)
     * seguia siendo la tasa real.
     */
    @Transactional
    public PedidoResponse recalcularTotales(Long id, JwtPrincipal principal) {
        Pedido pedido = buscarOFallar(id);
        List<PedidoDetalle> lineas = pedidoDetalleRepository.findByPedidoId(id);

        BigDecimal subtotalAnterior = pedido.getSubtotal() != null ? pedido.getSubtotal() : BigDecimal.ZERO;
        BigDecimal totalAnterior = pedido.getTotal();
        BigDecimal tasaIva = subtotalAnterior.signum() > 0 && pedido.getIva() != null
                ? pedido.getIva().divide(subtotalAnterior, 6, RoundingMode.HALF_UP)
                : BigDecimal.ZERO;

        BigDecimal nuevoSubtotal = lineas.stream()
                .filter(l -> !esLineaIva(l))
                .map(PedidoDetalle::getPrecioTotal)
                .filter(p -> p != null)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal nuevoIva = nuevoSubtotal.multiply(tasaIva).setScale(2, RoundingMode.HALF_UP);

        pedido.setSubtotal(nuevoSubtotal);
        pedido.setIva(nuevoIva);
        pedido.setTotal(nuevoSubtotal.add(nuevoIva));
        pedido.setActualizadoPorUsuario(principal != null ? principal.user() : null);
        pedido.setActualizadoEn(LocalDateTime.now());
        Pedido guardado = pedidoRepository.save(pedido);

        lineas.stream()
                .filter(PedidoService::esLineaIva)
                .findFirst()
                .ifPresent(ivaLinea -> {
                    ivaLinea.setPrecioUnitarioBase(nuevoIva);
                    ivaLinea.setPrecioUnitario(nuevoIva);
                    ivaLinea.setPrecioTotal(nuevoIva);
                    pedidoDetalleRepository.save(ivaLinea);
                });

        bitacoraService.registrar("pedido", id, "recalculo_totales",
                "Recalculo subtotal/total desde las lineas reales (antes: subtotal=" + subtotalAnterior + ", total=" + totalAnterior
                        + "; ahora: subtotal=" + nuevoSubtotal + ", total=" + guardado.getTotal() + ")",
                principal != null ? principal.user() : null);

        return toResponse(guardado);
    }

    private static boolean esLineaIva(PedidoDetalle linea) {
        return "otro".equals(linea.getTipoLinea()) && linea.getDescripcion() != null && linea.getDescripcion().startsWith("IVA (");
    }

    /**
     * Llamado desde operaciones-service cuando se cancela una remision que ya estaba "entregado"
     * (su volumen ya se habia acumulado via registrarEntrega -- cancelarla despues no la
     * revertia, dejando el pedido con mas entregado de lo real). Resta el volumen y, si hiciera
     * falta, regresa estatusGeneral de "completo" a "parcial" -- mismo criterio que ajustarVolumen.
     * Nunca baja de 0 ni se bloquea por el estatus actual del pedido (a diferencia de
     * registrarEntrega): cancelar una remision puede pasar en cualquier momento, incluso con el
     * pedido ya "completo". Pedido explicito del usuario (2026-12-17).
     */
    @Transactional
    public PedidoResponse revertirEntrega(Long id, RegistrarEntregaRequest request, String bearerToken) {
        Pedido pedido = buscarOFallar(id);
        if ("cancelado".equals(pedido.getEstatusGeneral())) {
            throw new EstadoInvalidoException("El pedido " + id + " esta cancelado, no se puede revertir una entrega");
        }

        List<PedidoDetalle> lineasProducto = pedidoDetalleRepository.findByPedidoId(id).stream()
                .filter(l -> "producto".equals(l.getTipoLinea()))
                .toList();
        if (lineasProducto.isEmpty()) {
            revertirEntregaEnEncabezado(pedido, request.getMetrosEntregados());
        } else {
            PedidoDetalle linea = resolverLinea(lineasProducto, request);
            BigDecimal totalLinea = linea.getVolumenEntregadoM3().subtract(request.getMetrosEntregados());
            if (totalLinea.signum() < 0) {
                totalLinea = BigDecimal.ZERO;
            }
            linea.setVolumenEntregadoM3(totalLinea);
            linea.setVolumenPendienteM3(linea.getVolumenSolicitadoM3().subtract(totalLinea));
            pedidoDetalleRepository.save(linea);

            BigDecimal sumEntregado = lineasProducto.stream().map(PedidoDetalle::getVolumenEntregadoM3).reduce(BigDecimal.ZERO, BigDecimal::add);
            BigDecimal sumPendiente = lineasProducto.stream().map(PedidoDetalle::getVolumenPendienteM3).reduce(BigDecimal.ZERO, BigDecimal::add);
            boolean todasLasLineasCompletas = lineasProducto.stream().allMatch(l -> l.getVolumenPendienteM3().signum() <= 0);

            pedido.setVolumenEntregadoM3(sumEntregado);
            pedido.setVolumenPendienteM3(sumPendiente);
            if (ESTATUS_PERMITEN_ENTREGA.contains(pedido.getEstatusGeneral()) || "completo".equals(pedido.getEstatusGeneral())) {
                pedido.setEstatusGeneral(todasLasLineasCompletas ? "completo" : "parcial");
            }
        }

        Pedido guardado = pedidoRepository.save(pedido);

        String descripcionReversion = "Se revirtio una entrega de " + request.getMetrosEntregados() + " m3 por cancelacion de remision"
                + (request.getRemisionId() != null ? " (remision " + request.getRemisionId() + ")" : "");
        bitacoraService.registrar("pedido", guardado.getId(), "entrega", descripcionReversion, null);

        return toResponse(guardado);
    }

    private void revertirEntregaEnEncabezado(Pedido pedido, BigDecimal metrosEntregados) {
        BigDecimal totalEntregado = pedido.getVolumenEntregadoM3().subtract(metrosEntregados);
        if (totalEntregado.signum() < 0) {
            totalEntregado = BigDecimal.ZERO;
        }
        pedido.setVolumenEntregadoM3(totalEntregado);
        pedido.setVolumenPendienteM3(pedido.getVolumenSolicitadoM3().subtract(totalEntregado));
        if (ESTATUS_PERMITEN_ENTREGA.contains(pedido.getEstatusGeneral()) || "completo".equals(pedido.getEstatusGeneral())) {
            pedido.setEstatusGeneral(totalEntregado.compareTo(pedido.getVolumenSolicitadoM3()) >= 0 ? "completo" : "parcial");
        }
    }

    /**
     * Llamado desde operaciones-service cuando se firma una remision de entrega.
     * Acumula el volumen entregado y avanza estatusGeneral a parcial/completo.
     */
    @Transactional
    public PedidoResponse registrarEntrega(Long id, RegistrarEntregaRequest request, String bearerToken) {
        Pedido pedido = buscarOFallar(id);
        if (!ESTATUS_PERMITEN_ENTREGA.contains(pedido.getEstatusGeneral())) {
            throw new EstadoInvalidoException("El pedido " + id + " no esta en un estatus que permita registrar entregas (estatus actual: "
                    + pedido.getEstatusGeneral() + ")");
        }

        List<PedidoDetalle> lineasProducto = pedidoDetalleRepository.findByPedidoId(id).stream()
                .filter(l -> "producto".equals(l.getTipoLinea()))
                .toList();
        if (lineasProducto.isEmpty()) {
            // Pedido legado (sin desglose por producto): igual que antes, se acumula solo a nivel encabezado.
            acumularEntregaEnEncabezado(pedido, request.getMetrosEntregados());
        } else {
            PedidoDetalle linea = resolverLinea(lineasProducto, request);
            BigDecimal totalLinea = linea.getVolumenEntregadoM3().add(request.getMetrosEntregados());
            if (totalLinea.compareTo(linea.getVolumenSolicitadoM3()) > 0) {
                totalLinea = linea.getVolumenSolicitadoM3();
            }
            linea.setVolumenEntregadoM3(totalLinea);
            linea.setVolumenPendienteM3(linea.getVolumenSolicitadoM3().subtract(totalLinea));
            pedidoDetalleRepository.save(linea);

            BigDecimal sumEntregado = lineasProducto.stream().map(PedidoDetalle::getVolumenEntregadoM3).reduce(BigDecimal.ZERO, BigDecimal::add);
            BigDecimal sumPendiente = lineasProducto.stream().map(PedidoDetalle::getVolumenPendienteM3).reduce(BigDecimal.ZERO, BigDecimal::add);
            boolean todasLasLineasCompletas = lineasProducto.stream().allMatch(l -> l.getVolumenPendienteM3().signum() <= 0);

            pedido.setVolumenEntregadoM3(sumEntregado);
            pedido.setVolumenPendienteM3(sumPendiente);
            pedido.setEstatusGeneral(todasLasLineasCompletas ? "completo" : "parcial");
        }

        Pedido guardado = pedidoRepository.save(pedido);
        if ("completo".equals(guardado.getEstatusGeneral())) {
            notificarAsesor(guardado, bearerToken);
            notificarFinanzasPedidoCompletado(guardado, bearerToken);
        }

        String descripcionEntrega = "Se registro una entrega de " + request.getMetrosEntregados() + " m3"
                + (request.getRemisionId() != null ? " (remision " + request.getRemisionId() + ")" : "");
        bitacoraService.registrar("pedido", guardado.getId(), "entrega", descripcionEntrega, null);

        return toResponse(guardado);
    }

    /** Tipos de linea cuyo volumen/cantidad se puede ajustar despues de creado el pedido --
     * "producto" desde el origen (ver javadoc de ajustarVolumen); "bombeo"/"servicio_adicional" se
     * agregan por pedido explicito del usuario (2026-12-05): tambien se puede necesitar mas o menos
     * m3 de bombeo, o mas/menos cantidad de un servicio adicional, ya con el pedido generado.
     * "flete_vacio"/"vacio_bombeo" ("Minimo de vacio"/"Minimo de bombeo") se agregan tambien (mismo
     * pedido, 2026-12-05): son un cargo minimo negociado por pedido, el volumen SI puede necesitar
     * ajuste. La linea sintetica de IVA ("otro") queda fuera a proposito. */
    private static final Set<String> TIPOS_LINEA_VOLUMEN_AJUSTABLE =
            Set.of("producto", "bombeo", "servicio_adicional", "flete_vacio", "vacio_bombeo");

    /** Tipos de linea cuyo precio unitario tambien se puede renegociar (no solo el volumen).
     * Originalmente solo "flete_vacio"/"vacio_bombeo" (cargo manual sin catalogo detras, a
     * diferencia de producto/bombeo/servicio_adicional que cobran el precio fijo del catalogo) --
     * 2026-12-05. Ampliado a producto/bombeo/servicio_adicional -- pedido explicito del usuario
     * (2026-12-17): poder renegociar tambien el precio de catalogo linea por linea (ej. descuento
     * puntual) y que recalcule subtotal/iva/total, mismo mecanismo que ya usa ajustarVolumen. */
    private static final Set<String> TIPOS_LINEA_PRECIO_AJUSTABLE =
            Set.of("producto", "bombeo", "servicio_adicional", "flete_vacio", "vacio_bombeo");

    /** Ajusta el volumen/cantidad (y por lo tanto el precioTotal) de UNA linea del pedido -- junta
     * de jefes 2026-11-05: "el cliente decide que en su ultima remision que aun va a salir necesita
     * mas o menos m3". Nunca baja de lo ya entregado (linea.volumenEntregadoM3). Decisiones de
     * negocio confirmadas por el usuario: (1) no se vuelve a pedir autorizacion de pago aunque el
     * monto suba -- se permite cobrar la diferencia despues o contra entrega; (2) este ajuste solo
     * ocurre el mismo dia de la entrega, antes de cualquier corte de comisiones, asi que nunca debe
     * tocar una comision ya generada (no se intenta detectar ni corregir eso aqui).
     */
    @Transactional
    public PedidoResponse ajustarVolumen(Long id, Long detalleId, AjustarVolumenPedidoRequest request, JwtPrincipal principal) {
        Pedido pedido = buscarOFallar(id);
        PedidoDetalle linea = pedidoDetalleRepository.findById(detalleId)
                .filter(l -> l.getPedido().getId().equals(id))
                .orElseThrow(() -> new ResourceNotFoundException("La linea " + detalleId + " no pertenece al pedido " + id));

        if (!TIPOS_LINEA_VOLUMEN_AJUSTABLE.contains(linea.getTipoLinea())) {
            throw new IllegalArgumentException("No se puede ajustar el volumen de una linea tipo '" + linea.getTipoLinea() + "'");
        }
        if (request.getNuevoVolumenM3().compareTo(linea.getVolumenEntregadoM3()) < 0) {
            throw new EstadoInvalidoException("El nuevo volumen (" + request.getNuevoVolumenM3()
                    + " m3) no puede ser menor a lo ya entregado de esta linea (" + linea.getVolumenEntregadoM3() + " m3)");
        }

        BigDecimal volumenAnterior = linea.getVolumenSolicitadoM3();
        BigDecimal precioUnitarioAnterior = linea.getPrecioUnitario();
        BigDecimal precioTotalAnterior = linea.getPrecioTotal();
        BigDecimal nuevoPrecioUnitario = request.getNuevoPrecioUnitario() != null ? request.getNuevoPrecioUnitario() : precioUnitarioAnterior;

        linea.setVolumenSolicitadoM3(request.getNuevoVolumenM3());
        linea.setVolumenPendienteM3(request.getNuevoVolumenM3().subtract(linea.getVolumenEntregadoM3()));
        linea.setPrecioUnitario(nuevoPrecioUnitario);
        linea.setPrecioTotal(nuevoPrecioUnitario.multiply(request.getNuevoVolumenM3()).setScale(2, RoundingMode.HALF_UP));
        pedidoDetalleRepository.save(linea);

        recalcularTotalesPorDeltaSubtotal(pedido, linea.getPrecioTotal().subtract(precioTotalAnterior));

        List<PedidoDetalle> lineasProducto = pedidoDetalleRepository.findByPedidoId(id).stream()
                .filter(l -> "producto".equals(l.getTipoLinea()))
                .toList();
        BigDecimal sumSolicitado = lineasProducto.stream().map(PedidoDetalle::getVolumenSolicitadoM3).reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal sumPendiente = lineasProducto.stream().map(PedidoDetalle::getVolumenPendienteM3).reduce(BigDecimal.ZERO, BigDecimal::add);
        boolean todasLasLineasCompletas = lineasProducto.stream().allMatch(l -> l.getVolumenPendienteM3().signum() <= 0);

        pedido.setVolumenSolicitadoM3(sumSolicitado);
        pedido.setVolumenPendienteM3(sumPendiente);
        // Si el pedido ya estaba "completo" y el ajuste sube el volumen (vuelve a quedar pendiente),
        // regresa a "parcial" -- mismo criterio que registrarEntrega, solo cuando el estatus actual
        // ya es uno de entrega (nunca toca pendiente_autorizacion_pago/autorizado/rechazado).
        if (ESTATUS_PERMITEN_ENTREGA.contains(pedido.getEstatusGeneral()) || "completo".equals(pedido.getEstatusGeneral())) {
            pedido.setEstatusGeneral(todasLasLineasCompletas ? "completo" : "parcial");
        }

        Pedido guardado = pedidoRepository.save(pedido);

        String cambioPrecio = nuevoPrecioUnitario.compareTo(precioUnitarioAnterior) != 0
                ? " (precio unitario $" + precioUnitarioAnterior + " -> $" + nuevoPrecioUnitario + ")" : "";
        String detalle = "Volumen ajustado de la linea " + detalleId + ": " + volumenAnterior + " m3 ($" + precioTotalAnterior
                + ") -> " + request.getNuevoVolumenM3() + " m3 ($" + linea.getPrecioTotal() + ")" + cambioPrecio + ". Motivo: " + request.getMotivo();
        bitacoraService.registrar("pedido", guardado.getId(), "ajuste_volumen", detalle, principal != null ? principal.user() : null);

        return toResponse(guardado);
    }

    /** Cambia el producto (ej. resistencia) de una linea del pedido -- junta de jefes 2026-11-05/06:
     * "el cliente requiera algun cambio de resistencia en su pedido". Cada resistencia es un
     * producto distinto en el catalogo (propia receta, propio precio) -- este cambio solo mueve
     * productoId/precio de la linea; la receta correcta la resuelve sola operaciones-service por
     * productoId+planta al generar la remision, sin cambios adicionales.
     *
     * Solo permitido mientras la linea no tenga nada entregado -- caso confirmado por el usuario:
     * "el pedido todavia no ha salido ninguna remision". NO protege contra una remision ya
     * "generada"/"programada" en operaciones-service que aun no entrega (ese caso quedo
     * explicitamente pendiente de definir, el usuario pidio dejarlo asi por ahora).
     */
    @Transactional
    public PedidoResponse cambiarProducto(Long id, Long detalleId, CambiarProductoPedidoRequest request, JwtPrincipal principal) {
        Pedido pedido = buscarOFallar(id);
        PedidoDetalle linea = pedidoDetalleRepository.findById(detalleId)
                .filter(l -> l.getPedido().getId().equals(id))
                .orElseThrow(() -> new ResourceNotFoundException("La linea " + detalleId + " no pertenece al pedido " + id));

        if (!"producto".equals(linea.getTipoLinea())) {
            throw new IllegalArgumentException("Solo se puede cambiar el producto de una linea tipo 'producto'");
        }
        if (linea.getVolumenEntregadoM3().signum() > 0) {
            throw new EstadoInvalidoException("No se puede cambiar el producto de la linea " + detalleId + ": ya tiene "
                    + linea.getVolumenEntregadoM3() + " m3 entregados. Solo se permite antes de que salga la primera remision.");
        }

        Long productoAnterior = linea.getProductoId();
        BigDecimal precioAnterior = linea.getPrecioUnitario();
        BigDecimal precioTotalAnterior = linea.getPrecioTotal();

        linea.setProductoId(request.getNuevoProductoId());
        linea.setPrecioUnitarioBase(request.getNuevoPrecioUnitario());
        linea.setPrecioUnitario(request.getNuevoPrecioUnitario());
        linea.setPrecioTotal(request.getNuevoPrecioUnitario().multiply(linea.getVolumenSolicitadoM3()).setScale(2, RoundingMode.HALF_UP));
        pedidoDetalleRepository.save(linea);

        // Hallazgo real (2026-12-08): a diferencia de ajustarVolumen, este metodo nunca llamaba a
        // recalcularTotalesPorDeltaSubtotal -- el header (subtotal/iva/total) se quedaba con el
        // precio del producto anterior para siempre, mientras que montoTotal (suma en vivo de las
        // lineas, ver toResponse) si reflejaba el cambio -- esa diferencia es justo lo que se veia
        // en "Lineas del pedido" (Subtotal/Total del header) vs "Estatus de pago" (montoTotal real).
        recalcularTotalesPorDeltaSubtotal(pedido, linea.getPrecioTotal().subtract(precioTotalAnterior));
        Pedido guardado = pedidoRepository.save(pedido);

        String detalle = "Producto de la linea " + detalleId + " cambiado de #" + productoAnterior + " ($" + precioAnterior
                + "/m3) a #" + request.getNuevoProductoId() + " ($" + request.getNuevoPrecioUnitario() + "/m3). Motivo: " + request.getMotivo();
        bitacoraService.registrar("pedido", pedido.getId(), "cambio_producto", detalle, principal != null ? principal.user() : null);

        return toResponse(guardado);
    }

    /** Elimina por completo una linea del pedido (producto o servicio) -- pedido explicito del
     * usuario (2026-12-16): "tener el botón de quitar el producto o servicio en lineas del pedido,
     * solo con permisos autorizados... y que ajuste los totales". Requiere permiso
     * pedidos.eliminar_linea (por ahora solo otorgado a Direccion/Supervisor, ver auth-service).
     *
     * Mismas guardas que cambiarProducto: solo mientras la linea no tenga nada entregado (antes de
     * que salga la primera remision) -- eliminar una linea ya facturada/entregada rompería la
     * trazabilidad de esa remision. La linea sintetica de IVA ("otro", ver esLineaIva) no se puede
     * eliminar aqui, se maneja aparte con /pedidos/{id}/iva. Tampoco se permite dejar el pedido sin
     * ninguna linea real -- para eso existe cancelar().
     */
    @Transactional
    public PedidoResponse eliminarLinea(Long id, Long detalleId, JwtPrincipal principal) {
        Pedido pedido = buscarOFallar(id);
        PedidoDetalle linea = pedidoDetalleRepository.findById(detalleId)
                .filter(l -> l.getPedido().getId().equals(id))
                .orElseThrow(() -> new ResourceNotFoundException("La linea " + detalleId + " no pertenece al pedido " + id));

        if (List.of("cancelado", "completo").contains(pedido.getEstatusGeneral())) {
            throw new EstadoInvalidoException("No se puede eliminar lineas de un pedido " + pedido.getEstatusGeneral());
        }
        if (esLineaIva(linea)) {
            throw new IllegalArgumentException("La linea de IVA no se elimina aqui -- usa /pedidos/{id}/iva (aplicarIva=false)");
        }
        BigDecimal entregado = linea.getVolumenEntregadoM3();
        if (entregado != null && entregado.signum() > 0) {
            throw new EstadoInvalidoException("No se puede eliminar la linea " + detalleId + ": ya tiene " + entregado
                    + " m3 entregados. Solo se permite antes de que salga la primera remision.");
        }

        long otrasLineasReales = pedidoDetalleRepository.findByPedidoId(id).stream()
                .filter(l -> !esLineaIva(l) && !l.getId().equals(detalleId))
                .count();
        if (otrasLineasReales == 0) {
            throw new EstadoInvalidoException("No se puede eliminar la unica linea del pedido " + id + " -- cancela el pedido en su lugar.");
        }

        BigDecimal precioTotalAnterior = linea.getPrecioTotal() != null ? linea.getPrecioTotal() : BigDecimal.ZERO;
        String descripcionLinea = descripcionLineaParaBitacora(linea);
        pedidoDetalleRepository.delete(linea);

        recalcularTotalesPorDeltaSubtotal(pedido, precioTotalAnterior.negate());

        List<PedidoDetalle> lineasProducto = pedidoDetalleRepository.findByPedidoId(id).stream()
                .filter(l -> "producto".equals(l.getTipoLinea()))
                .toList();
        BigDecimal sumSolicitado = lineasProducto.stream().map(PedidoDetalle::getVolumenSolicitadoM3).reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal sumPendiente = lineasProducto.stream().map(PedidoDetalle::getVolumenPendienteM3).reduce(BigDecimal.ZERO, BigDecimal::add);
        pedido.setVolumenSolicitadoM3(sumSolicitado);
        pedido.setVolumenPendienteM3(sumPendiente);
        pedido.setActualizadoPorUsuario(principal != null ? principal.user() : null);
        pedido.setActualizadoEn(LocalDateTime.now());

        Pedido guardado = pedidoRepository.save(pedido);

        String detalleBitacora = "Se elimino la linea " + detalleId + " (" + descripcionLinea + ", $" + precioTotalAnterior + ")";
        bitacoraService.registrar("pedido", guardado.getId(), "eliminar_linea", detalleBitacora, principal != null ? principal.user() : null);

        return toResponse(guardado);
    }

    private String descripcionLineaParaBitacora(PedidoDetalle linea) {
        String tipo = linea.getTipoLinea() != null ? linea.getTipoLinea() : "producto";
        return switch (tipo) {
            case "producto" -> "producto #" + linea.getProductoId();
            case "bombeo" -> "bombeo (servicio #" + linea.getServicioBombeoId() + ")";
            case "servicio_adicional" -> "servicio adicional #" + linea.getServicioAdicionalId();
            default -> linea.getDescripcion() != null ? tipo + ": " + linea.getDescripcion() : tipo;
        };
    }

    @Transactional
    public PedidoResponse cambiarPlanta(Long id, CambiarPlantaPedidoRequest request, JwtPrincipal principal) {
        Pedido pedido = buscarOFallar(id);
        if (pedido.getVolumenEntregadoM3().signum() > 0) {
            throw new EstadoInvalidoException("No se puede cambiar la planta del pedido " + id + ": ya tiene "
                    + pedido.getVolumenEntregadoM3() + " m3 entregados. Solo se permite antes de que salga la primera remision.");
        }

        Long plantaAnterior = pedido.getPlantaId();
        pedido.setPlantaId(request.getNuevaPlantaId());
        String usuario = principal != null ? principal.user() : null;
        pedido.setActualizadoPorUsuario(usuario);
        pedido.setActualizadoEn(LocalDateTime.now());
        Pedido guardado = pedidoRepository.save(pedido);

        bitacoraService.registrar("pedido", guardado.getId(), "cambio_planta",
                "Planta cambiada de #" + plantaAnterior + " a #" + request.getNuevaPlantaId(), usuario);

        return toResponse(guardado);
    }

    /** Reasignar la obra de entrega -- pedido explicito del usuario (2026-12-07). Mismo criterio que
     * cambiarPlanta: solo mientras no tenga nada entregado todavia. */
    @Transactional
    public PedidoResponse cambiarObra(Long id, CambiarObraPedidoRequest request, JwtPrincipal principal) {
        Pedido pedido = buscarOFallar(id);
        if (pedido.getVolumenEntregadoM3().signum() > 0) {
            throw new EstadoInvalidoException("No se puede cambiar la obra del pedido " + id + ": ya tiene "
                    + pedido.getVolumenEntregadoM3() + " m3 entregados. Solo se permite antes de que salga la primera remision.");
        }
        Obra obraNueva = obraRepository.findById(request.getNuevaObraId())
                .orElseThrow(() -> new ResourceNotFoundException("Obra no encontrada: " + request.getNuevaObraId()));

        Long obraAnteriorId = pedido.getObra() != null ? pedido.getObra().getId() : null;
        pedido.setObra(obraNueva);
        String usuario = principal != null ? principal.user() : null;
        pedido.setActualizadoPorUsuario(usuario);
        pedido.setActualizadoEn(LocalDateTime.now());
        Pedido guardado = pedidoRepository.save(pedido);

        bitacoraService.registrar("pedido", guardado.getId(), "cambio_obra",
                "Obra cambiada de #" + obraAnteriorId + " a #" + obraNueva.getId() + " (" + obraNueva.getNombre() + ")", usuario);

        return toResponse(guardado);
    }

    private static final Set<String> ESTATUS_BLOQUEAN_AJUSTE_IVA = Set.of("cancelado", "completo");

    /** Agrega o quita el IVA de un pedido ya creado -- pedido explicito del usuario (2026-12-07):
     * "el IVA si es posible, que tenga su opcion de agregar IVA o quitar IVA". A diferencia de
     * volumenSolicitadoM3/condicionPago (bloqueados fuera de "pendiente de autorizacion" en
     * actualizar()), esto puede necesitarse ya autorizado el pedido -- por eso vive en su propio
     * endpoint con su propio permiso (pedidos.ajustar_iva) en vez de la regla general. Bloqueado
     * solo en estatus terminales (cancelado/completo), para no alterar montos de algo ya cerrado. */
    @Transactional
    public PedidoResponse cambiarIva(Long id, CambiarIvaPedidoRequest request, JwtPrincipal principal, String bearerToken) {
        Pedido pedido = buscarOFallar(id);
        if (ESTATUS_BLOQUEAN_AJUSTE_IVA.contains(pedido.getEstatusGeneral())) {
            throw new EstadoInvalidoException("No se puede ajustar el IVA de un pedido " + pedido.getEstatusGeneral());
        }

        PedidoDetalle lineaIvaExistente = pedidoDetalleRepository.findByPedidoId(id).stream()
                .filter(l -> "otro".equals(l.getTipoLinea()) && l.getDescripcion() != null && l.getDescripcion().startsWith("IVA ("))
                .findFirst().orElse(null);

        String detalleBitacora;
        if (Boolean.TRUE.equals(request.getAplicarIva())) {
            if (lineaIvaExistente != null) {
                throw new EstadoInvalidoException("El pedido " + id + " ya tiene IVA aplicado");
            }
            BigDecimal porcentajeIva;
            try {
                porcentajeIva = catalogoClient.obtenerTarifas(pedido.getPlantaId(), bearerToken).getPorcentajeIva();
            } catch (Exception e) {
                throw new EstadoInvalidoException("No se pudo obtener la tasa de IVA de la planta del pedido: " + e.getMessage());
            }
            if (porcentajeIva == null || porcentajeIva.signum() <= 0) {
                throw new EstadoInvalidoException("La planta del pedido no tiene un % de IVA configurado");
            }
            BigDecimal subtotal = pedido.getSubtotal() != null ? pedido.getSubtotal() : BigDecimal.ZERO;
            BigDecimal nuevoIva = subtotal.multiply(porcentajeIva).divide(BigDecimal.valueOf(100), 2, RoundingMode.HALF_UP);
            pedido.setIva(nuevoIva);
            pedido.setTotal(subtotal.add(nuevoIva));
            pedidoDetalleRepository.save(PedidoDetalle.builder()
                    .pedido(pedido)
                    .tipoLinea("otro")
                    .volumenSolicitadoM3(BigDecimal.ZERO)
                    .volumenPendienteM3(BigDecimal.ZERO)
                    .precioUnitarioBase(nuevoIva)
                    .precioUnitario(nuevoIva)
                    .precioTotal(nuevoIva)
                    .descripcion("IVA (" + porcentajeIva + "%)")
                    .build());
            detalleBitacora = "Agrego IVA (" + porcentajeIva + "%, " + nuevoIva + ")";
        } else {
            if (lineaIvaExistente == null) {
                throw new EstadoInvalidoException("El pedido " + id + " no tiene IVA aplicado");
            }
            BigDecimal ivaAnterior = pedido.getIva() != null ? pedido.getIva() : BigDecimal.ZERO;
            pedidoDetalleRepository.delete(lineaIvaExistente);
            pedido.setIva(BigDecimal.ZERO);
            pedido.setTotal(pedido.getSubtotal() != null ? pedido.getSubtotal() : BigDecimal.ZERO);
            detalleBitacora = "Quito IVA (" + ivaAnterior + ")";
        }

        String usuario = principal != null ? principal.user() : null;
        pedido.setActualizadoPorUsuario(usuario);
        pedido.setActualizadoEn(LocalDateTime.now());
        Pedido guardado = pedidoRepository.save(pedido);

        bitacoraService.registrar("pedido", guardado.getId(), "ajuste_iva", detalleBitacora, usuario);

        return toResponse(guardado);
    }

    private static final String ESTATUS_CANCELADO = "cancelado";

    /** Cancela un pedido -- pedido explicito del usuario (2026-12-02): el rol Ventas necesita poder
     * cancelarlo sin pedirselo a Direccion, pero SOLO mientras operaciones-service no tenga ninguna
     * remision activa todavia (ver OperacionesClient.tieneRemisiones -- una remision cancelada no
     * cuenta, nunca comprometio de verdad un camion/receta de planta). */
    @Transactional
    public PedidoResponse cancelar(Long id, CancelarPedidoRequest request, JwtPrincipal principal, String bearerToken) {
        Pedido pedido = buscarOFallar(id);
        if (ESTATUS_CANCELADO.equals(pedido.getEstatusGeneral())) {
            throw new EstadoInvalidoException("El pedido " + id + " ya esta cancelado");
        }
        if (operacionesClient.tieneRemisiones(id, bearerToken)) {
            throw new EstadoInvalidoException("No se puede cancelar el pedido " + id
                    + ": ya tiene remisiones generadas en operaciones-service");
        }

        String estatusAnterior = pedido.getEstatusGeneral();
        pedido.setEstatusGeneral(ESTATUS_CANCELADO);
        String usuario = principal != null ? principal.user() : null;
        pedido.setActualizadoPorUsuario(usuario);
        pedido.setActualizadoEn(LocalDateTime.now());
        Pedido guardado = pedidoRepository.save(pedido);

        String detalle = "Pedido cancelado (estatus anterior: " + estatusAnterior + ")"
                + (request != null && request.getMotivo() != null && !request.getMotivo().isBlank() ? ". Motivo: " + request.getMotivo() : "");
        bitacoraService.registrar("pedido", guardado.getId(), "cancelacion", detalle, usuario);

        return toResponse(guardado);
    }

    private void notificarAsesor(Pedido pedido, String bearerToken) {
        if (pedido.getAsesor() == null || pedido.getAsesor().getUsuarioId() == null) {
            return;
        }
        try {
            notificacionClient.crear(pedido.getAsesor().getUsuarioId(), "pedido", "Pedido entregado",
                    "El pedido " + pedido.getFolio() + " ya se entrego por completo.", "pedido", pedido.getId(), bearerToken);
        } catch (Exception e) {
            log.warn("No se pudo notificar al asesor del pedido {}: {}", pedido.getId(), e.getMessage());
        }
    }

    /** Genera la prefactura automatica en finanzas-service cuando el cliente tiene
     * modalidadFacturacion=por_pedido -- finanzas-service resuelve esa preferencia por su cuenta
     * (ver PrefacturaService.procesarEventoPedidoCompletado), aqui solo se avisa del evento. Una
     * falla nunca bloquea que el pedido quede marcado como completo. */
    private void notificarFinanzasPedidoCompletado(Pedido pedido, String bearerToken) {
        try {
            finanzasClient.notificarPedidoCompletado(pedido.getId(), bearerToken);
        } catch (Exception e) {
            log.warn("No se pudo notificar a finanzas-service el pedido completado {}: {}", pedido.getId(), e.getMessage());
        }
    }

    private void acumularEntregaEnEncabezado(Pedido pedido, BigDecimal metrosEntregados) {
        BigDecimal totalEntregado = pedido.getVolumenEntregadoM3().add(metrosEntregados);
        if (totalEntregado.compareTo(pedido.getVolumenSolicitadoM3()) > 0) {
            totalEntregado = pedido.getVolumenSolicitadoM3();
        }
        pedido.setVolumenEntregadoM3(totalEntregado);
        pedido.setVolumenPendienteM3(pedido.getVolumenSolicitadoM3().subtract(totalEntregado));
        pedido.setEstatusGeneral(totalEntregado.compareTo(pedido.getVolumenSolicitadoM3()) >= 0 ? "completo" : "parcial");
    }

    private PedidoDetalle resolverLinea(List<PedidoDetalle> lineas, RegistrarEntregaRequest request) {
        if (request.getPedidoDetalleId() != null) {
            return lineas.stream()
                    .filter(l -> l.getId().equals(request.getPedidoDetalleId()))
                    .findFirst()
                    .orElseThrow(() -> new ResourceNotFoundException(
                            "La linea " + request.getPedidoDetalleId() + " no pertenece a este pedido"));
        }
        if (request.getProductoId() != null) {
            return lineas.stream()
                    .filter(l -> request.getProductoId().equals(l.getProductoId()))
                    .findFirst()
                    .orElseThrow(() -> new ResourceNotFoundException(
                            "El pedido no tiene una linea para el producto " + request.getProductoId()));
        }
        if (lineas.size() == 1) {
            return lineas.get(0);
        }
        throw new IllegalArgumentException(
                "Este pedido tiene mas de un producto; debe indicar pedidoDetalleId o productoId para saber que linea entregar");
    }

    @Transactional(readOnly = true)
    public AvancePedidoResponse avance(Long id) {
        Pedido pedido = buscarOFallar(id);
        List<PedidoAutorizacion> autorizaciones = autorizacionRepository.findByPedidoId(id);

        return AvancePedidoResponse.builder()
                .pedidoId(pedido.getId())
                .folio(pedido.getFolio())
                .estatusPedido(pedido.getEstatusGeneral())
                .autorizaciones(autorizaciones.stream().map(this::toAutorizacionResponse).toList())
                .seguimientoEntregaDisponible(false)
                .ultimaActualizacion(LocalDateTime.now())
                .build();
    }

    protected Pedido buscarOFallar(Long id) {
        return pedidoRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Pedido no encontrado: " + id));
    }

    private boolean esAsesorComercial(JwtPrincipal principal) {
        return principal != null && "Asesor Comercial".equals(principal.rol());
    }

    private AsesorComercial miAsesor(JwtPrincipal principal) {
        return asesorRepository.findByUsuarioId(principal.usuarioId())
                .orElseThrow(() -> new ResourceNotFoundException(
                        "El usuario " + principal.usuarioId() + " no tiene un asesor comercial asociado"));
    }

    private AutorizacionResponse toAutorizacionResponse(PedidoAutorizacion autorizacion) {
        return AutorizacionResponse.builder()
                .id(autorizacion.getId())
                .pedidoId(autorizacion.getPedido().getId())
                .tipo(autorizacion.getTipo())
                .autorizadoPor(autorizacion.getAutorizadoPor())
                .fechaAutorizacion(autorizacion.getFechaAutorizacion())
                .resultado(autorizacion.getResultado())
                .motivo(autorizacion.getMotivo())
                .createdAt(autorizacion.getCreatedAt())
                .build();
    }

    PedidoResponse toResponse(Pedido pedido) {
        List<PedidoDetalle> lineas = pedidoDetalleRepository.findByPedidoId(pedido.getId());
        BigDecimal montoTotal = lineas.stream()
                .map(PedidoDetalle::getPrecioTotal)
                .filter(java.util.Objects::nonNull)
                .reduce(BigDecimal.ZERO, BigDecimal::add);

        return PedidoResponse.builder()
                .id(pedido.getId())
                .folio(pedido.getFolio())
                .cotizacionId(pedido.getCotizacion() != null ? pedido.getCotizacion().getId() : null)
                .clienteId(pedido.getCliente().getId())
                .clienteNombre(pedido.getCliente().getNombre())
                .clienteTelefono(pedido.getCliente().getTelefono())
                .obraId(pedido.getObra() != null ? pedido.getObra().getId() : null)
                .obraNombre(pedido.getObra() != null ? pedido.getObra().getNombre() : null)
                .plantaId(pedido.getPlantaId())
                .asesorId(pedido.getAsesor() != null ? pedido.getAsesor().getId() : null)
                .asesorNombre(pedido.getAsesor() != null ? pedido.getAsesor().getNombre() : null)
                .volumenSolicitadoM3(pedido.getVolumenSolicitadoM3())
                .volumenEntregadoM3(pedido.getVolumenEntregadoM3())
                .volumenPendienteM3(pedido.getVolumenPendienteM3())
                .tipoServicio(pedido.getTipoServicio())
                .fechaProgramada(pedido.getFechaProgramada())
                .horarioEntrega(pedido.getHorarioEntrega())
                .elementoConstructivoId(pedido.getElementoConstructivoId())
                .distanciaKm(pedido.getDistanciaKm())
                .zonaPrecio(pedido.getZonaPrecio())
                .porcentajeRecargoForaneo(pedido.getPorcentajeRecargoForaneo())
                .condicionPago(pedido.getCondicionPago())
                .diasCredito(pedido.getDiasCredito())
                .formaPago(pedido.getCotizacion() != null ? pedido.getCotizacion().getFormaPago() : null)
                .montoTotal(montoTotal)
                .subtotal(pedido.getSubtotal())
                .iva(pedido.getIva())
                .total(pedido.getTotal())
                .estatusPagoAutorizacion(pedido.getEstatusPagoAutorizacion())
                .estatusLogisticaAutorizacion(pedido.getEstatusLogisticaAutorizacion())
                .estatusGeneral(pedido.getEstatusGeneral())
                .motivoRechazo(pedido.getMotivoRechazo())
                .createdAt(pedido.getCreatedAt())
                .creadoPorUsuario(pedido.getCreadoPorUsuario())
                .actualizadoPorUsuario(pedido.getActualizadoPorUsuario())
                .actualizadoEn(pedido.getActualizadoEn())
                .productos(lineas.stream().map(this::toItemResponse).toList())
                .build();
    }

    private PedidoItemResponse toItemResponse(PedidoDetalle linea) {
        return PedidoItemResponse.builder()
                .id(linea.getId())
                .tipoLinea(linea.getTipoLinea())
                .productoId(linea.getProductoId())
                .servicioBombeoId(linea.getServicioBombeoId())
                .servicioAdicionalId(linea.getServicioAdicionalId())
                .volumenSolicitadoM3(linea.getVolumenSolicitadoM3())
                .volumenEntregadoM3(linea.getVolumenEntregadoM3())
                .volumenPendienteM3(linea.getVolumenPendienteM3())
                .precioUnitarioBase(linea.getPrecioUnitarioBase())
                .precioUnitario(linea.getPrecioUnitario())
                .precioTotal(linea.getPrecioTotal())
                .descripcion(linea.getDescripcion())
                .build();
    }

    /**
     * Recordatorio de vencimiento de credito: una vez al dia, revisa pedidos a credito (no
     * rechazados, con dias de credito y fecha programada capturados, no avisados todavia) y, si
     * faltan {@link #DIAS_AVISO_VENCIMIENTO_CREDITO} dias o menos para vencer (incluye ya vencidos,
     * diasRestantes negativo), notifica al asesor del pedido; si ya esta vencido, notifica ademas a
     * todos los usuarios del rol Direccion. Se dispara una sola vez por pedido (recordatorioCreditoEnviado).
     *
     * Vencimiento = fechaProgramada + diasCredito -- no se guarda, se calcula (mismo criterio que
     * el vencimiento de ordenes de compra a proveedores en finanzas-service). No verifica si el
     * pedido ya se liquido de verdad (eso vive en Pago, finanzas-service); si Pagos/Finanzas marca
     * el pedido como "liquidado" al cobrar, deja de ser candidato aqui.
     */
    @Scheduled(cron = "0 0 8 * * *")
    @Transactional
    public void enviarRecordatoriosCredito() {
        List<Pedido> candidatos = pedidoRepository
                .findByCondicionPagoAndDiasCreditoIsNotNullAndFechaProgramadaIsNotNullAndRecordatorioCreditoEnviadoFalseAndEstatusGeneralNot(
                        "credito", "rechazado");

        LocalDate hoy = LocalDate.now();
        for (Pedido pedido : candidatos) {
            LocalDate vencimiento = pedido.getFechaProgramada().plusDays(pedido.getDiasCredito());
            long diasRestantes = ChronoUnit.DAYS.between(hoy, vencimiento);
            if (diasRestantes > DIAS_AVISO_VENCIMIENTO_CREDITO) {
                continue;
            }

            boolean vencido = diasRestantes < 0;
            String titulo = vencido ? "Crédito vencido" : "Crédito por vencer";
            String mensaje = vencido
                    ? "El crédito del pedido " + pedido.getFolio() + " venció hace " + (-diasRestantes) + " día(s) (" + vencimiento + ")."
                    : "El crédito del pedido " + pedido.getFolio() + " vence en " + diasRestantes + " día(s) (" + vencimiento + ").";

            boolean enviado = true;

            if (pedido.getAsesor() != null && pedido.getAsesor().getUsuarioId() != null) {
                try {
                    notificacionClient.crear(pedido.getAsesor().getUsuarioId(), "credito", titulo, mensaje, "pedido", pedido.getId(), null);
                } catch (Exception e) {
                    log.warn("No se pudo notificar al asesor del pedido {} sobre vencimiento de credito: {}", pedido.getId(), e.getMessage());
                    enviado = false;
                }
            }

            if (vencido) {
                try {
                    List<AuthClient.UsuarioInfo> direccion = authClient.listarUsuariosPorRol(ROL_DIRECCION);
                    for (AuthClient.UsuarioInfo usuario : direccion) {
                        notificacionClient.crear(usuario.getId(), "credito", titulo, mensaje, "pedido", pedido.getId(), null);
                    }
                } catch (Exception e) {
                    log.warn("No se pudo notificar a Direccion sobre credito vencido del pedido {}: {}", pedido.getId(), e.getMessage());
                    enviado = false;
                }
            }

            if (enviado) {
                pedido.setRecordatorioCreditoEnviado(true);
                pedidoRepository.save(pedido);
            }
        }
    }
}
