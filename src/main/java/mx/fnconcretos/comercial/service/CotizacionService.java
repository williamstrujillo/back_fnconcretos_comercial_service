package mx.fnconcretos.comercial.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import mx.fnconcretos.comercial.client.CatalogoClient;
import mx.fnconcretos.comercial.client.FinanzasClient;
import mx.fnconcretos.comercial.client.GoogleMapsClient;
import mx.fnconcretos.comercial.client.WhatsAppClient;
import mx.fnconcretos.comercial.dto.request.CorregirMargenCotizacionRequest;
import mx.fnconcretos.comercial.dto.request.CotizacionItemRequest;
import mx.fnconcretos.comercial.dto.request.CotizacionRequest;
import mx.fnconcretos.comercial.dto.request.ConvertirPedidoRequest;
import mx.fnconcretos.comercial.dto.request.EstatusRequest;
import mx.fnconcretos.comercial.dto.request.EnviarWhatsAppDestinatariosRequest;
import mx.fnconcretos.comercial.dto.request.PedidoDirectoRequest;
import mx.fnconcretos.comercial.dto.response.CondicionesSnapshotResponse;
import mx.fnconcretos.comercial.dto.response.CotizacionItemResponse;
import mx.fnconcretos.comercial.dto.response.CotizacionResponse;
import mx.fnconcretos.comercial.dto.response.PedidoItemResponse;
import mx.fnconcretos.comercial.dto.response.PedidoResponse;
import mx.fnconcretos.comercial.dto.response.WhatsAppDestinatarioResultado;
import mx.fnconcretos.comercial.dto.response.WhatsAppEnvioDestinatariosResponse;
import mx.fnconcretos.comercial.dto.response.WhatsAppEnvioResponse;
import mx.fnconcretos.comercial.entity.AsesorComercial;
import mx.fnconcretos.comercial.entity.Cliente;
import mx.fnconcretos.comercial.entity.ContactoCliente;
import mx.fnconcretos.comercial.entity.Cotizacion;
import mx.fnconcretos.comercial.entity.CotizacionDetalle;
import mx.fnconcretos.comercial.entity.Obra;
import mx.fnconcretos.comercial.entity.Pedido;
import mx.fnconcretos.comercial.entity.PedidoDetalle;
import mx.fnconcretos.comercial.exception.EstadoInvalidoException;
import mx.fnconcretos.comercial.exception.ResourceNotFoundException;
import mx.fnconcretos.comercial.repository.ContactoClienteRepository;
import mx.fnconcretos.comercial.repository.CotizacionDetalleRepository;
import mx.fnconcretos.comercial.repository.CotizacionRepository;
import mx.fnconcretos.comercial.repository.PedidoDetalleRepository;
import mx.fnconcretos.comercial.repository.PedidoRepository;
import mx.fnconcretos.comercial.security.JwtPrincipal;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

@Slf4j
@Service
@RequiredArgsConstructor
public class CotizacionService {

    private final CotizacionRepository cotizacionRepository;
    private final CotizacionDetalleRepository cotizacionDetalleRepository;
    private final PedidoRepository pedidoRepository;
    private final PedidoDetalleRepository pedidoDetalleRepository;
    private final ClienteService clienteService;
    private final ObraService obraService;
    private final ContactoClienteRepository contactoClienteRepository;
    private final AsesorComercialService asesorService;
    private final CatalogoClient catalogoClient;
    private final GoogleMapsClient googleMapsClient;
    private final WhatsAppClient whatsAppClient;
    private final FinanzasClient finanzasClient;
    private final CotizacionCompartidaService cotizacionCompartidaService;
    private final BitacoraService bitacoraService;
    private final ObjectMapper objectMapper;

    @Value("${negocio.descuento.min-sin-factura}")
    private BigDecimal descuentoMinSinFactura;

    @Value("${negocio.descuento.max-sin-factura}")
    private BigDecimal descuentoMaxSinFactura;

    @Value("${negocio.descuento.min-con-factura}")
    private BigDecimal descuentoMinConFactura;

    @Value("${negocio.descuento.max-con-factura}")
    private BigDecimal descuentoMaxConFactura;

    @Value("${negocio.descuento.min-asesor}")
    private BigDecimal descuentoMinAsesor;

    @Value("${negocio.descuento.max-asesor}")
    private BigDecimal descuentoMaxAsesor;

    @Value("${negocio.precio-foraneo.umbral-1-km}")
    private BigDecimal umbralForaneo1Km;

    @Value("${negocio.precio-foraneo.umbral-2-km}")
    private BigDecimal umbralForaneo2Km;

    @Value("${negocio.precio-foraneo.porcentaje-1}")
    private BigDecimal porcentajeForaneo1;

    @Value("${negocio.precio-foraneo.porcentaje-2}")
    private BigDecimal porcentajeForaneo2;

    @Transactional(readOnly = true)
    public List<CotizacionResponse> listar(Long clienteId, String estatus, String q, Long plantaId, JwtPrincipal principal) {
        return listar(clienteId, estatus, q, plantaId, null, null, principal);
    }

    public List<CotizacionResponse> listar(Long clienteId, String estatus, String q, Long plantaId,
                                            String clienteNombre, LocalDate fecha, JwtPrincipal principal) {
        Specification<Cotizacion> spec = Specification.where(null);

        if (clienteId != null) {
            spec = spec.and((root, query, cb) -> cb.equal(root.get("cliente").get("id"), clienteId));
        }
        if (plantaId != null) {
            spec = spec.and((root, query, cb) -> cb.equal(root.get("plantaId"), plantaId));
        }
        if (estatus != null && !estatus.isBlank()) {
            spec = spec.and((root, query, cb) -> cb.equal(root.get("estatus"), estatus));
        }
        if (q != null && !q.isBlank()) {
            String like = "%" + q.toLowerCase() + "%";
            spec = spec.and((root, query, cb) -> cb.like(cb.lower(root.get("folio")), like));
        }
        // Busca por nombre de cliente -- tanto el registrado (cliente.nombre) como el de una
        // cotizacion simple sin cliente dado de alta todavia (clienteNombreLibre). Pedido explicito
        // del usuario (2026-12-17), como 2da forma de buscar en el buscador de "Nuevo pedido".
        if (clienteNombre != null && !clienteNombre.isBlank()) {
            String like = "%" + clienteNombre.toLowerCase() + "%";
            spec = spec.and((root, query, cb) -> cb.or(
                    cb.like(cb.lower(root.get("cliente").get("nombre")), like),
                    cb.like(cb.lower(root.get("clienteNombreLibre")), like)));
        }
        // Busca por fecha en que se creo la cotizacion (createdAt, un dia completo). 3ra forma de
        // buscar, mismo pedido.
        if (fecha != null) {
            LocalDateTime inicio = fecha.atStartOfDay();
            LocalDateTime fin = fecha.plusDays(1).atStartOfDay();
            spec = spec.and((root, query, cb) -> cb.and(
                    cb.greaterThanOrEqualTo(root.get("createdAt"), inicio),
                    cb.lessThan(root.get("createdAt"), fin)));
        }
        if (esAsesorComercial(principal)) {
            Long miAsesorId = miAsesor(principal).getId();
            spec = spec.and((root, query, cb) -> cb.equal(root.get("asesor").get("id"), miAsesorId));
        }

        return cotizacionRepository.findAll(spec).stream().map(this::toResponse).toList();
    }

    @Transactional
    public CotizacionResponse crear(CotizacionRequest request, JwtPrincipal principal, String bearerToken) {
        if (request.getClienteId() == null && (request.getClienteNombreLibre() == null || request.getClienteNombreLibre().isBlank())) {
            throw new IllegalArgumentException("Indica un cliente registrado (clienteId) o al menos su nombre (clienteNombreLibre)");
        }
        // Cotizacion simple (prospecto sin registrar todavia): clienteId null, solo el nombre en
        // texto libre. No se puede convertir a pedido hasta que se vincule un cliente real (ver
        // convertirAPedido) -- la obra tambien queda solo en texto en ese caso.
        Cliente cliente = request.getClienteId() != null ? clienteService.buscarOFallar(request.getClienteId()) : null;
        Obra obra = request.getObraId() != null ? obraService.buscarOFallar(request.getObraId()) : null;
        ContactoCliente contacto = request.getContactoId() != null ? buscarContactoOFallar(request.getContactoId()) : null;
        // Un Asesor Comercial solo puede cotizar para un cliente propio, y la cotizacion siempre
        // queda a su nombre -- se ignora cualquier asesorId distinto que venga en el request. Con
        // cotizacion simple (cliente null, prospecto nuevo) no aplica esa validacion de propiedad.
        AsesorComercial asesor;
        if (esAsesorComercial(principal)) {
            asesor = miAsesor(principal);
            if (cliente != null && (cliente.getAsesorAsignado() == null || !cliente.getAsesorAsignado().getId().equals(asesor.getId()))) {
                throw new ResourceNotFoundException("Cliente no encontrado: " + request.getClienteId());
            }
        } else {
            asesor = request.getAsesorId() != null ? asesorService.buscarOFallar(request.getAsesorId()) : null;
        }

        BigDecimal descuento = request.getPorcentajeDescuento() != null ? request.getPorcentajeDescuento() : BigDecimal.ZERO;
        validarDescuento(descuento, request.getRequiereFactura(), principal);
        validarDescuentosLinea(request.getProductos(), principal);

        CatalogoClient.PlantaTarifas tarifas = catalogoClient.obtenerTarifas(request.getPlantaId(), bearerToken);
        BigDecimal distanciaKm = calcularDistanciaKm(obra, tarifas);
        ZonaPrecio zona = resolverZonaPrecio(distanciaKm);
        List<CotizacionDetalle> lineas = calcularLineas(request.getProductos(), tarifas, descuento, principal, zona.porcentajeRecargo());
        BigDecimal volumenTotal = volumenTotalProducto(lineas);
        BigDecimal subtotal = precioTotalLineas(lineas);
        BigDecimal precioUnitarioPrimero = precioUnitarioPrimerProducto(lineas);
        boolean requiereFactura = Boolean.TRUE.equals(request.getRequiereFactura());
        BigDecimal porcentajeIvaAplicado = requiereFactura ? porcentajeIvaDePlanta(tarifas) : null;
        BigDecimal iva = calcularIva(subtotal, porcentajeIvaAplicado);
        CondicionesResueltas condiciones = resolverCondiciones(request.getTipoCondicionId(), bearerToken);

        Cotizacion cotizacion = Cotizacion.builder()
                .folio(generarFolio())
                .cliente(cliente)
                .clienteNombreLibre(cliente == null ? request.getClienteNombreLibre().trim() : null)
                .obra(obra)
                .obraNombreLibre(obra == null && request.getObraNombreLibre() != null ? request.getObraNombreLibre().trim() : null)
                .contacto(contacto)
                .plantaId(request.getPlantaId())
                .asesor(asesor)
                .volumenM3(volumenTotal)
                .tipoServicio(request.getTipoServicio() != null ? request.getTipoServicio() : "directo")
                .fechaSuministroEstimada(request.getFechaSuministroEstimada())
                .horarioEntrega(request.getHorarioEntrega())
                .elementoConstructivoId(request.getElementoConstructivoId())
                .distanciaKm(distanciaKm)
                .zonaPrecio(zona.zona())
                .porcentajeRecargoForaneo(zona.porcentajeRecargo())
                .formaPago(request.getFormaPago() != null ? request.getFormaPago() : "efectivo")
                .requiereFactura(requiereFactura)
                .porcentajeDescuento(descuento)
                .precioUnitario(precioUnitarioPrimero)
                .subtotal(subtotal)
                .iva(iva)
                .porcentajeIva(porcentajeIvaAplicado)
                .precioTotal(subtotal.add(iva))
                .observaciones(request.getObservaciones())
                .tipoCondicionId(condiciones.tipoCondicionId())
                .condicionesSnapshot(condiciones.snapshotJson())
                .creadoPorUsuario(principal != null ? principal.user() : null)
                .actualizadoPorUsuario(principal != null ? principal.user() : null)
                .actualizadoEn(LocalDateTime.now())
                .build();

        Cotizacion guardada = cotizacionRepository.save(cotizacion);
        lineas.forEach(linea -> linea.setCotizacion(guardada));
        cotizacionDetalleRepository.saveAll(lineas);

        bitacoraService.registrar("cotizacion", guardada.getId(), "creacion",
                "Creo la cotizacion " + guardada.getFolio(), guardada.getCreadoPorUsuario());

        return toResponse(guardada);
    }

    @Transactional(readOnly = true)
    public CotizacionResponse obtener(Long id, JwtPrincipal principal) {
        return toResponse(buscarPropiaOFallar(id, principal));
    }

    /** Usado por catalogo-service antes de borrar un tipo de condicion (unico caso donde ese
     * servicio llama hacia comercial-service, al reves de lo normal). */
    @Transactional(readOnly = true)
    public boolean usaTipoCondicion(Long tipoCondicionId) {
        return cotizacionRepository.existsByTipoCondicionId(tipoCondicionId);
    }

    /**
     * Notifica al cliente por WhatsApp que su cotizacion ya esta lista, usando la plantilla
     * aprobada por Meta "cotizacion_lista" (es_MX). Disparo manual (boton "Enviar por WhatsApp" en
     * la ficha de cotizacion) — no automatico, para que el asesor decida el momento. Incluye el
     * boton con el link publico de la cotizacion (mismo patron que "pedido_confirmado").
     */
    @Transactional
    public WhatsAppEnvioResponse enviarWhatsApp(Long id, String bearerToken) {
        CotizacionResponse cotizacion = toResponse(buscarOFallar(id));
        if (cotizacion.getClienteId() == null) {
            throw new EstadoInvalidoException("Esta cotizacion es simple (cliente sin registrar todavia) -- da de alta al cliente real y vinculalo antes de mandarle WhatsApp");
        }
        Cliente cliente = clienteService.buscarOFallar(cotizacion.getClienteId());
        if (cliente.getTelefono() == null || cliente.getTelefono().isBlank()) {
            throw new EstadoInvalidoException("El cliente no tiene telefono registrado");
        }

        String tokenCompartido = cotizacionCompartidaService.obtenerOCrearToken(id, bearerToken).getToken();

        List<String> parametros = List.of(
                cotizacion.getClienteNombre() != null ? cotizacion.getClienteNombre() : cliente.getNombre(),
                cotizacion.getFolio(),
                formatearMonto(cotizacion.getMontoTotal()),
                cotizacion.getAsesorNombre() != null ? cotizacion.getAsesorNombre() : "—"
        );
        whatsAppClient.enviarPlantilla(cliente.getTelefono(), "cotizacion_lista", "es_MX", parametros, tokenCompartido);

        return WhatsAppEnvioResponse.builder().enviado(true).telefono(cliente.getTelefono()).build();
    }

    /**
     * Igual que {@link #enviarWhatsApp(Long, String)} pero a varios destinatarios a la vez: el
     * cliente (si incluirCliente) y/o contactos puntuales del cliente (contactoIds). Un destinatario
     * sin telefono o que Meta rechace no aborta a los demas -- queda registrado en "resultados" con
     * su propio error. Pedido explicito del usuario (2026-12-18).
     */
    @Transactional
    public WhatsAppEnvioDestinatariosResponse enviarWhatsAppDestinatarios(Long id, EnviarWhatsAppDestinatariosRequest request,
                                                                           String bearerToken, JwtPrincipal principal) {
        if (!request.isIncluirCliente() && (request.getContactoIds() == null || request.getContactoIds().isEmpty())) {
            throw new IllegalArgumentException("Debes indicar al menos un destinatario (incluirCliente o contactoIds)");
        }
        CotizacionResponse cotizacion = toResponse(buscarOFallar(id));
        if (cotizacion.getClienteId() == null) {
            throw new EstadoInvalidoException("Esta cotizacion es simple (cliente sin registrar todavia) -- da de alta al cliente real y vinculalo antes de mandarle WhatsApp");
        }
        Cliente cliente = clienteService.buscarOFallar(cotizacion.getClienteId());
        List<ContactoCliente> contactos = resolverContactosDestinatarios(request.getContactoIds(), cliente.getId());

        String tokenCompartido = cotizacionCompartidaService.obtenerOCrearToken(id, bearerToken).getToken();
        List<String> parametros = List.of(
                cotizacion.getClienteNombre() != null ? cotizacion.getClienteNombre() : cliente.getNombre(),
                cotizacion.getFolio(),
                formatearMonto(cotizacion.getMontoTotal()),
                cotizacion.getAsesorNombre() != null ? cotizacion.getAsesorNombre() : "—"
        );

        List<WhatsAppDestinatarioResultado> resultados = enviarATodos(
                request.isIncluirCliente(), cliente, contactos, "cotizacion_lista", parametros, tokenCompartido);

        bitacoraService.registrar("cotizacion", id, "envio",
                "Envio la cotizacion por WhatsApp a " + resultados.size() + " destinatario(s): " + resumenDestinatarios(resultados),
                principal != null ? principal.user() : null);

        return WhatsAppEnvioDestinatariosResponse.builder().resultados(resultados).build();
    }

    /** Valida que cada contactoId pertenezca al cliente del recurso que se esta enviando -- 400 si no. */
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

    /** Envia a cliente (si aplica) + contactos, descartando numeros duplicados dentro de la misma
     * solicitud (se marcan como no enviados con su propio error en vez de mandarse dos veces). */
    private List<WhatsAppDestinatarioResultado> enviarATodos(boolean incluirCliente, Cliente cliente,
            List<ContactoCliente> contactos, String plantilla, List<String> parametros, String parametroBoton) {
        List<WhatsAppDestinatarioResultado> resultados = new ArrayList<>();
        Set<String> telefonosEnviados = new HashSet<>();
        if (incluirCliente) {
            resultados.add(enviarConDedup(null, cliente.getTelefono(), plantilla, parametros, parametroBoton, telefonosEnviados));
        }
        for (ContactoCliente contacto : contactos) {
            resultados.add(enviarConDedup(contacto.getId(), contacto.getTelefono(), plantilla, parametros, parametroBoton, telefonosEnviados));
        }
        return resultados;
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

    private String resumenDestinatarios(List<WhatsAppDestinatarioResultado> resultados) {
        return resultados.stream()
                .map(r -> (r.isEnviado() ? "" : "[FALLO] ") + (r.getTelefono() != null ? r.getTelefono() : "(sin telefono)"))
                .collect(Collectors.joining(", "));
    }

    private String formatearMonto(BigDecimal monto) {
        return monto == null ? "0.00" : String.format("%,.2f", monto);
    }

    @Transactional
    public CotizacionResponse actualizar(Long id, CotizacionRequest request, JwtPrincipal principal, String bearerToken) {
        Cotizacion cotizacion = buscarPropiaOFallar(id, principal);
        if ("convertida".equals(cotizacion.getEstatus())) {
            throw new EstadoInvalidoException("No se puede modificar una cotizacion ya convertida a pedido");
        }

        BigDecimal descuento = request.getPorcentajeDescuento() != null ? request.getPorcentajeDescuento() : BigDecimal.ZERO;
        validarDescuento(descuento, request.getRequiereFactura(), principal);
        validarDescuentosLinea(request.getProductos(), principal);

        CatalogoClient.PlantaTarifas tarifas = catalogoClient.obtenerTarifas(request.getPlantaId(), bearerToken);

        // Solo se vuelve a llamar a Google Maps si cambio la obra/planta o si nunca se pudo calcular
        // antes -- evita gastar cuota del API en cada edicion (ej. solo tocar el descuento). La
        // zona/recargo foraneo se recalculan siempre que distanciaKm se recalcule (regla 5 del
        // pedido original: "recalcular cuando cambie la obra o la planta").
        boolean obraOplantaCambio = !java.util.Objects.equals(cotizacion.getObra() != null ? cotizacion.getObra().getId() : null, request.getObraId())
                || !java.util.Objects.equals(cotizacion.getPlantaId(), request.getPlantaId());
        Obra obraNueva = request.getObraId() != null ? obraService.buscarOFallar(request.getObraId()) : null;
        BigDecimal distanciaKm = (obraOplantaCambio || cotizacion.getDistanciaKm() == null)
                ? calcularDistanciaKm(obraNueva, tarifas)
                : cotizacion.getDistanciaKm();
        ZonaPrecio zona = resolverZonaPrecio(distanciaKm);

        List<CotizacionDetalle> lineas = calcularLineas(request.getProductos(), tarifas, descuento, principal, zona.porcentajeRecargo());
        BigDecimal volumenTotal = volumenTotalProducto(lineas);
        BigDecimal subtotal = precioTotalLineas(lineas);
        BigDecimal precioUnitarioPrimero = precioUnitarioPrimerProducto(lineas);
        boolean requiereFactura = request.getRequiereFactura() != null ? request.getRequiereFactura() : Boolean.TRUE.equals(cotizacion.getRequiereFactura());
        BigDecimal porcentajeIvaAplicado = requiereFactura ? porcentajeIvaDePlanta(tarifas) : null;
        BigDecimal iva = calcularIva(subtotal, porcentajeIvaAplicado);
        CondicionesResueltas condiciones = resolverCondiciones(request.getTipoCondicionId(), bearerToken);

        if (request.getClienteId() == null && (request.getClienteNombreLibre() == null || request.getClienteNombreLibre().isBlank())) {
            throw new IllegalArgumentException("Indica un cliente registrado (clienteId) o al menos su nombre (clienteNombreLibre)");
        }
        // Mandar clienteId aqui es tambien como se "formaliza" una cotizacion simple (vincula un
        // cliente real por primera vez) -- requisito para poder convertirla a pedido despues.
        Cliente clienteNuevo = request.getClienteId() != null ? clienteService.buscarOFallar(request.getClienteId()) : null;
        if (clienteNuevo != null && esAsesorComercial(principal)) {
            Long miAsesorId = miAsesor(principal).getId();
            if (clienteNuevo.getAsesorAsignado() == null || !clienteNuevo.getAsesorAsignado().getId().equals(miAsesorId)) {
                throw new ResourceNotFoundException("Cliente no encontrado: " + request.getClienteId());
            }
        }
        cotizacion.setCliente(clienteNuevo);
        cotizacion.setClienteNombreLibre(clienteNuevo == null ? request.getClienteNombreLibre().trim() : null);
        cotizacion.setObra(obraNueva);
        cotizacion.setObraNombreLibre(obraNueva == null && request.getObraNombreLibre() != null ? request.getObraNombreLibre().trim() : null);
        cotizacion.setContacto(request.getContactoId() != null ? buscarContactoOFallar(request.getContactoId()) : null);
        cotizacion.setPlantaId(request.getPlantaId());
        // Un Asesor Comercial nunca puede reasignar su cotizacion a otro asesor.
        if (!esAsesorComercial(principal)) {
            cotizacion.setAsesor(request.getAsesorId() != null ? asesorService.buscarOFallar(request.getAsesorId()) : null);
        }
        cotizacion.setVolumenM3(volumenTotal);
        if (request.getTipoServicio() != null) cotizacion.setTipoServicio(request.getTipoServicio());
        cotizacion.setFechaSuministroEstimada(request.getFechaSuministroEstimada());
        cotizacion.setHorarioEntrega(request.getHorarioEntrega());
        cotizacion.setElementoConstructivoId(request.getElementoConstructivoId());
        cotizacion.setDistanciaKm(distanciaKm);
        cotizacion.setZonaPrecio(zona.zona());
        cotizacion.setPorcentajeRecargoForaneo(zona.porcentajeRecargo());
        if (request.getFormaPago() != null) cotizacion.setFormaPago(request.getFormaPago());
        cotizacion.setRequiereFactura(requiereFactura);
        cotizacion.setPorcentajeDescuento(descuento);
        cotizacion.setPrecioUnitario(precioUnitarioPrimero);
        cotizacion.setSubtotal(subtotal);
        cotizacion.setIva(iva);
        cotizacion.setPorcentajeIva(porcentajeIvaAplicado);
        cotizacion.setPrecioTotal(subtotal.add(iva));
        cotizacion.setObservaciones(request.getObservaciones());
        cotizacion.setTipoCondicionId(condiciones.tipoCondicionId());
        cotizacion.setCondicionesSnapshot(condiciones.snapshotJson());
        cotizacion.setActualizadoPorUsuario(principal != null ? principal.user() : null);
        cotizacion.setActualizadoEn(LocalDateTime.now());

        Cotizacion guardada = cotizacionRepository.save(cotizacion);
        cotizacionDetalleRepository.deleteByCotizacionId(guardada.getId());
        lineas.forEach(linea -> linea.setCotizacion(guardada));
        cotizacionDetalleRepository.saveAll(lineas);

        bitacoraService.registrar("cotizacion", guardada.getId(), "actualizacion",
                "Actualizo los datos de la cotizacion", guardada.getActualizadoPorUsuario());

        return toResponse(guardada);
    }

    /**
     * Corrige el % de margen general de una cotizacion que se guardo mal (ej. capturaron 2% en vez
     * de 0%) -- a diferencia de actualizar(), SI funciona con la cotizacion ya "convertida", porque
     * ese es justo el caso que se necesita corregir (el error ya viaja en un pedido). Solo recalcula
     * el margen general: no reabre volumenes, lineas, cliente/obra/planta ni condiciones -- para eso
     * sigue existiendo actualizar() mientras la cotizacion no este convertida.
     *
     * Si ya existe un pedido generado a partir de esta cotizacion, propaga el mismo recalculo a sus
     * lineas (pedido_detalle) y a su subtotal/iva/total -- siempre que el pedido todavia no tenga
     * nada entregado (ninguna remision firmada todavia); si ya entrego algo, re-cotizar retroactivo
     * ya no es seguro (el cliente ya recibio concreto a un precio que ya se le comunico/factura) y se
     * rechaza con 409.
     */
    @Transactional
    public CotizacionResponse corregirMargen(Long id, CorregirMargenCotizacionRequest request, JwtPrincipal principal) {
        Cotizacion cotizacion = cotizacionRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Cotizacion no encontrada: " + id));

        BigDecimal nuevoMargen = request.getNuevoPorcentajeDescuento();
        BigDecimal margenAnterior = cotizacion.getPorcentajeDescuento();
        String usuario = principal != null ? principal.user() : null;

        List<CotizacionDetalle> lineas = cotizacionDetalleRepository.findByCotizacionId(id);
        for (CotizacionDetalle linea : lineas) {
            if ("producto".equals(linea.getTipoLinea())) {
                BigDecimal margenLinea = linea.getPorcentajeDescuentoLinea() != null ? linea.getPorcentajeDescuentoLinea() : BigDecimal.ZERO;
                linea.setPrecioTotal(precioConMargen(linea.getPrecioUnitario(), linea.getVolumenM3(), nuevoMargen, margenLinea));
            }
        }
        cotizacionDetalleRepository.saveAll(lineas);

        BigDecimal subtotal = precioTotalLineas(lineas);
        BigDecimal iva = calcularIva(subtotal, cotizacion.getPorcentajeIva());
        cotizacion.setPorcentajeDescuento(nuevoMargen);
        cotizacion.setSubtotal(subtotal);
        cotizacion.setIva(iva);
        cotizacion.setPrecioTotal(subtotal.add(iva));
        cotizacion.setActualizadoPorUsuario(usuario);
        cotizacion.setActualizadoEn(LocalDateTime.now());
        Cotizacion guardada = cotizacionRepository.save(cotizacion);

        String detalleBitacora = "Corrigio el margen de " + margenAnterior + "% a " + nuevoMargen + "%"
                + (request.getMotivo() != null && !request.getMotivo().isBlank() ? ": " + request.getMotivo() : "");
        bitacoraService.registrar("cotizacion", guardada.getId(), "correccion_margen", detalleBitacora, usuario);

        pedidoRepository.findByCotizacionId(id).ifPresent(pedido -> propagarMargenAPedido(pedido, lineas, guardada, detalleBitacora, usuario));

        return toResponse(guardada);
    }

    private void propagarMargenAPedido(Pedido pedido, List<CotizacionDetalle> lineasCotizacion, Cotizacion cotizacion,
                                        String detalleBitacora, String usuario) {
        List<PedidoDetalle> lineasPedido = pedidoDetalleRepository.findByPedidoId(pedido.getId());
        boolean tieneEntregas = (pedido.getVolumenEntregadoM3() != null && pedido.getVolumenEntregadoM3().signum() > 0)
                || lineasPedido.stream().anyMatch(l -> l.getVolumenEntregadoM3() != null && l.getVolumenEntregadoM3().signum() > 0);
        if (tieneEntregas) {
            throw new EstadoInvalidoException("No se puede corregir el margen: el pedido " + pedido.getFolio()
                    + " ya tiene volumen entregado (alguna remision ya salio con el precio anterior)");
        }

        // Empareja cada linea de producto de la cotizacion con su correspondiente en el pedido por
        // productoId -- mismo criterio que convertirAPedido para generarlas, en el mismo orden.
        java.util.Iterator<CotizacionDetalle> itCotizacion = lineasCotizacion.stream()
                .filter(l -> "producto".equals(l.getTipoLinea())).iterator();
        for (PedidoDetalle lineaPedido : lineasPedido) {
            if (!"producto".equals(lineaPedido.getTipoLinea())) continue;
            if (!itCotizacion.hasNext()) break;
            CotizacionDetalle lineaCotizacion = itCotizacion.next();
            lineaPedido.setPrecioTotal(lineaCotizacion.getPrecioTotal());
        }

        BigDecimal subtotalPedido = lineasPedido.stream()
                .filter(l -> "producto".equals(l.getTipoLinea()) || "bombeo".equals(l.getTipoLinea())
                        || "flete_vacio".equals(l.getTipoLinea()) || "vacio_bombeo".equals(l.getTipoLinea())
                        || "servicio_adicional".equals(l.getTipoLinea()))
                .map(PedidoDetalle::getPrecioTotal)
                .reduce(BigDecimal.ZERO, BigDecimal::add);

        // La linea sintetica "otro" (IVA, ver convertirAPedido) se actualiza al nuevo monto de IVA
        // ya recalculado en la cotizacion; si la cotizacion no lleva factura no deberia existir
        // ninguna, pero se ajusta por si acaso.
        lineasPedido.stream()
                .filter(l -> "otro".equals(l.getTipoLinea()))
                .forEach(lineaIva -> {
                    lineaIva.setPrecioUnitarioBase(cotizacion.getIva());
                    lineaIva.setPrecioUnitario(cotizacion.getIva());
                    lineaIva.setPrecioTotal(cotizacion.getIva());
                    lineaIva.setDescripcion("IVA (" + cotizacion.getPorcentajeIva() + "%)");
                });
        pedidoDetalleRepository.saveAll(lineasPedido);

        pedido.setSubtotal(subtotalPedido);
        pedido.setIva(cotizacion.getIva());
        pedido.setTotal(subtotalPedido.add(cotizacion.getIva()));
        pedido.setActualizadoPorUsuario(usuario);
        pedido.setActualizadoEn(LocalDateTime.now());
        pedidoRepository.save(pedido);

        bitacoraService.registrar("pedido", pedido.getId(), "correccion_margen",
                detalleBitacora + " (propagado desde la cotizacion " + cotizacion.getFolio() + ")", usuario);
    }

    @Transactional
    public CotizacionResponse cambiarEstatus(Long id, EstatusRequest request, JwtPrincipal principal) {
        Cotizacion cotizacion = buscarPropiaOFallar(id, principal);
        if ("convertida".equals(cotizacion.getEstatus())) {
            throw new EstadoInvalidoException("No se puede cambiar el estatus de una cotizacion ya convertida a pedido");
        }
        String estatusAnterior = cotizacion.getEstatus();
        String usuario = principal != null ? principal.user() : null;
        cotizacion.setEstatus(request.getEstatus());
        cotizacion.setActualizadoPorUsuario(usuario);
        cotizacion.setActualizadoEn(LocalDateTime.now());
        Cotizacion guardada = cotizacionRepository.save(cotizacion);

        bitacoraService.registrar("cotizacion", guardada.getId(), "cambio_estatus",
                "Cambio el estatus de " + estatusAnterior + " a " + request.getEstatus(), usuario);

        return toResponse(guardada);
    }

    @Transactional
    public CotizacionResponse duplicar(Long id, JwtPrincipal principal) {
        Cotizacion origen = buscarPropiaOFallar(id, principal);

        String usuario = principal != null ? principal.user() : null;
        Cotizacion copia = Cotizacion.builder()
                .folio(generarFolio())
                .cliente(origen.getCliente())
                .clienteNombreLibre(origen.getClienteNombreLibre())
                .obra(origen.getObra())
                .obraNombreLibre(origen.getObraNombreLibre())
                .contacto(origen.getContacto())
                .plantaId(origen.getPlantaId())
                .asesor(origen.getAsesor())
                .volumenM3(origen.getVolumenM3())
                .tipoServicio(origen.getTipoServicio())
                .fechaSuministroEstimada(origen.getFechaSuministroEstimada())
                .horarioEntrega(origen.getHorarioEntrega())
                .elementoConstructivoId(origen.getElementoConstructivoId())
                .distanciaKm(origen.getDistanciaKm())
                .zonaPrecio(origen.getZonaPrecio())
                .porcentajeRecargoForaneo(origen.getPorcentajeRecargoForaneo())
                .formaPago(origen.getFormaPago())
                .requiereFactura(origen.getRequiereFactura())
                .porcentajeDescuento(origen.getPorcentajeDescuento())
                .precioUnitario(origen.getPrecioUnitario())
                .precioTotal(origen.getPrecioTotal())
                .observaciones(origen.getObservaciones())
                .tipoCondicionId(origen.getTipoCondicionId())
                .condicionesSnapshot(origen.getCondicionesSnapshot())
                .cotizacionOrigen(origen)
                .creadoPorUsuario(usuario)
                .actualizadoPorUsuario(usuario)
                .actualizadoEn(LocalDateTime.now())
                .build();

        Cotizacion guardada = cotizacionRepository.save(copia);

        List<CotizacionDetalle> lineasOrigen = cotizacionDetalleRepository.findByCotizacionId(origen.getId());
        List<CotizacionDetalle> copiaLineas = lineasOrigen.stream()
                .map(linea -> CotizacionDetalle.builder()
                        .cotizacion(guardada)
                        .tipoLinea(linea.getTipoLinea())
                        .productoId(linea.getProductoId())
                        .servicioBombeoId(linea.getServicioBombeoId())
                        .servicioAdicionalId(linea.getServicioAdicionalId())
                        .volumenM3(linea.getVolumenM3())
                        .precioUnitarioBase(linea.getPrecioUnitarioBase())
                        .precioUnitario(linea.getPrecioUnitario())
                        .precioTotal(linea.getPrecioTotal())
                        .descripcion(linea.getDescripcion())
                        .precioFijo(linea.getPrecioFijo())
                        .build())
                .toList();
        cotizacionDetalleRepository.saveAll(copiaLineas);

        bitacoraService.registrar("cotizacion", guardada.getId(), "creacion",
                "Duplico la cotizacion " + origen.getFolio(), usuario);

        return toResponse(guardada);
    }

    @Transactional
    /** Precio real por m3 ya cobrado en esta linea (precioTotal/volumen) -- a diferencia de
     * CotizacionDetalle.precioUnitario (precio ANTES del descuento/margen negociado, ver
     * calcularLineas), este es el que debe heredar PedidoDetalle para que un ajuste de volumen
     * posterior (PedidoService.ajustarVolumen) siga cobrando la tarifa realmente negociada. Si el
     * volumen es 0 (no deberia pasar en una linea facturable) se regresa el precioUnitario tal
     * cual, para no dividir entre cero. */
    private BigDecimal precioUnitarioEfectivo(CotizacionDetalle linea) {
        if (linea.getVolumenM3() == null || linea.getVolumenM3().signum() == 0) {
            return linea.getPrecioUnitario();
        }
        return linea.getPrecioTotal().divide(linea.getVolumenM3(), 2, RoundingMode.HALF_UP);
    }

    public PedidoResponse convertirAPedido(Long id, ConvertirPedidoRequest request, JwtPrincipal principal, String bearerToken) {
        Cotizacion cotizacion = buscarPropiaOFallar(id, principal);
        if (!"listo".equals(cotizacion.getEstatus())) {
            throw new EstadoInvalidoException("Solo se puede convertir a pedido una cotizacion en estatus 'listo'");
        }
        if (cotizacion.getCliente() == null) {
            throw new EstadoInvalidoException("Esta cotizacion es simple (cliente \"" + cotizacion.getClienteNombreLibre()
                    + "\" sin registrar todavia) -- da de alta al cliente real y vinculalo (editar la cotizacion con su clienteId) antes de convertir a pedido");
        }

        List<CotizacionDetalle> lineasCotizacion = cotizacionDetalleRepository.findByCotizacionId(cotizacion.getId());
        if (lineasCotizacion.isEmpty()) {
            throw new EstadoInvalidoException("La cotizacion " + id + " no tiene productos registrados, no se puede convertir a pedido");
        }

        String usuario = principal != null ? principal.user() : null;
        Pedido pedido = Pedido.builder()
                .folio(generarFolioPedido())
                .cotizacion(cotizacion)
                .cliente(cotizacion.getCliente())
                .obra(cotizacion.getObra())
                .plantaId(cotizacion.getPlantaId())
                .asesor(cotizacion.getAsesor())
                .volumenSolicitadoM3(cotizacion.getVolumenM3())
                .volumenPendienteM3(cotizacion.getVolumenM3())
                .tipoServicio(cotizacion.getTipoServicio())
                .fechaProgramada(request.getFechaProgramada())
                .horarioEntrega(cotizacion.getHorarioEntrega())
                .elementoConstructivoId(cotizacion.getElementoConstructivoId())
                .distanciaKm(cotizacion.getDistanciaKm())
                .zonaPrecio(cotizacion.getZonaPrecio())
                .porcentajeRecargoForaneo(cotizacion.getPorcentajeRecargoForaneo())
                // condicionPago ya no es obligatoria en el request (pedido explicito del usuario,
                // 2026-12-10: "solo como informativo") -- si se omite, cae en el default real de
                // Pedido.condicionPago ("liquidado") en vez de pasar null a una columna NOT NULL.
                .condicionPago(request.getCondicionPago() != null && !request.getCondicionPago().isBlank()
                        ? request.getCondicionPago() : "liquidado")
                .diasCredito(request.getDiasCredito())
                .condicionesSnapshot(cotizacion.getCondicionesSnapshot())
                .subtotal(cotizacion.getSubtotal())
                .iva(cotizacion.getIva())
                .total(cotizacion.getPrecioTotal())
                .creadoPorUsuario(usuario)
                .actualizadoPorUsuario(usuario)
                .actualizadoEn(LocalDateTime.now())
                .build();

        Pedido guardado = pedidoRepository.save(pedido);

        List<PedidoDetalle> lineasPedido = new java.util.ArrayList<>(lineasCotizacion.stream()
                .map(linea -> PedidoDetalle.builder()
                        .pedido(guardado)
                        .tipoLinea(linea.getTipoLinea())
                        .productoId(linea.getProductoId())
                        .servicioBombeoId(linea.getServicioBombeoId())
                        .servicioAdicionalId(linea.getServicioAdicionalId())
                        .volumenSolicitadoM3(linea.getVolumenM3())
                        .volumenPendienteM3(linea.getVolumenM3())
                        .precioUnitarioBase(linea.getPrecioUnitarioBase())
                        // precioUnitarioEfectivo (no linea.getPrecioUnitario()): CotizacionDetalle.
                        // precioUnitario es el precio ANTES del descuento/margen negociado (ver
                        // calcularLineas -- precioTotal ya trae el descuento aplicado, precioUnitario
                        // no). PedidoDetalle no tiene columna de descuento, asi que su precioUnitario
                        // debe ser el precio REAL ya con descuento, o un ajuste de volumen posterior
                        // (PedidoService.ajustarVolumen, que recalcula precioTotal = precioUnitario *
                        // volumen) perderia el descuento negociado. Hallazgo real del usuario
                        // (2026-12-10): pedido con -9% de ajuste de margen en la cotizacion
                        // ($2,533.66 -> $2,324.46/m3) que, tras un ajuste de volumen, volvio a cobrar
                        // el precio base sin descuento.
                        .precioUnitario(precioUnitarioEfectivo(linea))
                        .precioTotal(linea.getPrecioTotal())
                        .descripcion(linea.getDescripcion())
                        .build())
                .toList());

        // El pedido no tiene un campo de header para el total (ni subtotal/iva) -- su monto se
        // deriva SIEMPRE sumando pedido_detalle.precioTotal (ver PedidoInfo.getImporteTotal en
        // finanzas-service, y el frontend). Para que ese total siga incluyendo el IVA despues de
        // convertir, se agrega una linea "otro" con el monto de iva ya calculado en la cotizacion
        // -- mas simple que agregar subtotal/iva/total a Pedido y actualizar todo lo que ya deriva
        // el total sumando lineas.
        if (cotizacion.getIva() != null && cotizacion.getIva().signum() > 0) {
            lineasPedido.add(PedidoDetalle.builder()
                    .pedido(guardado)
                    .tipoLinea("otro")
                    .volumenSolicitadoM3(BigDecimal.ZERO)
                    .volumenPendienteM3(BigDecimal.ZERO)
                    .precioUnitarioBase(cotizacion.getIva())
                    .precioUnitario(cotizacion.getIva())
                    .precioTotal(cotizacion.getIva())
                    .descripcion("IVA (" + cotizacion.getPorcentajeIva() + "%)")
                    .build());
        }
        pedidoDetalleRepository.saveAll(lineasPedido);

        cotizacion.setEstatus("convertida");
        cotizacionRepository.save(cotizacion);

        bitacoraService.registrar("cotizacion", cotizacion.getId(), "conversion",
                "Convirtio la cotizacion en el pedido " + guardado.getFolio(), usuario);
        bitacoraService.registrar("pedido", guardado.getId(), "creacion",
                "Creado a partir de la cotizacion " + cotizacion.getFolio(), usuario);

        aplicarSaldoAFavorCliente(guardado, lineasPedido, bearerToken);

        return toPedidoResponse(guardado, lineasPedido);
    }

    private static final List<String> TIPOS_LINEA_PEDIDO_DIRECTO = List.of("producto", "bombeo", "flete_vacio", "vacio_bombeo", "servicio_adicional", "otro");

    /**
     * Pedido sin pasar por una cotizacion previa (pedido explicito del usuario, 2026-12-01). Dos
     * modos, segun PedidoDirectoRequest.cotizacionId:
     * - presente: delega a convertirAPedido tal cual (mismos cliente/obra/planta/lineas/precios
     *   de esa cotizacion) -- este metodo solo le pasa fechaProgramada/condicionPago/diasCredito.
     * - ausente: pedido 100% manual -- cliente/planta/lineas vienen del request, precioUnitario de
     *   cada linea se captura a mano (sin el motor de margen/flete automatico de Cotizacion). Sigue
     *   el mismo patron de "linea sintetica de IVA" que convertirAPedido (ver comentario ahi) para
     *   que el total del pedido, derivado siempre sumando pedido_detalle, incluya el IVA.
     */
    @Transactional
    public PedidoResponse crearPedidoDirecto(PedidoDirectoRequest request, JwtPrincipal principal, String bearerToken) {
        if (request.getCotizacionId() != null) {
            ConvertirPedidoRequest conversion = new ConvertirPedidoRequest(
                    request.getFechaProgramada(), request.getCondicionPago(), request.getDiasCredito());
            return convertirAPedido(request.getCotizacionId(), conversion, principal, bearerToken);
        }

        if (request.getClienteId() == null) {
            throw new IllegalArgumentException("Indica un cliente (clienteId) o una cotizacion (cotizacionId) de donde tomar los datos");
        }
        if (request.getPlantaId() == null) {
            throw new IllegalArgumentException("Indica la planta (plantaId)");
        }
        if (request.getLineas() == null || request.getLineas().isEmpty()) {
            throw new IllegalArgumentException("Indica al menos una linea con su precio");
        }
        for (PedidoDirectoRequest.LineaDirectaRequest linea : request.getLineas()) {
            String tipoLinea = linea.getTipoLinea() != null ? linea.getTipoLinea() : "producto";
            if (!TIPOS_LINEA_PEDIDO_DIRECTO.contains(tipoLinea)) {
                throw new IllegalArgumentException("tipoLinea invalido: " + tipoLinea);
            }
            if ("producto".equals(tipoLinea) && linea.getProductoId() == null) {
                throw new IllegalArgumentException("productoId es obligatorio en una linea tipoLinea=producto");
            }
        }

        Cliente cliente = clienteService.buscarOFallar(request.getClienteId());
        Obra obra = request.getObraId() != null ? obraService.buscarOFallar(request.getObraId()) : null;

        AsesorComercial asesor;
        if (esAsesorComercial(principal)) {
            asesor = miAsesor(principal);
            if (cliente.getAsesorAsignado() == null || !cliente.getAsesorAsignado().getId().equals(asesor.getId())) {
                throw new ResourceNotFoundException("Cliente no encontrado: " + request.getClienteId());
            }
        } else {
            asesor = request.getAsesorId() != null ? asesorService.buscarOFallar(request.getAsesorId()) : null;
        }

        BigDecimal subtotal = request.getLineas().stream()
                .map(l -> l.getPrecioUnitario().multiply(l.getVolumenM3()).setScale(2, RoundingMode.HALF_UP))
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        boolean requiereFactura = Boolean.TRUE.equals(request.getRequiereFactura());
        BigDecimal porcentajeIva = null;
        if (requiereFactura) {
            CatalogoClient.PlantaTarifas tarifas = catalogoClient.obtenerTarifas(request.getPlantaId(), bearerToken);
            porcentajeIva = porcentajeIvaDePlanta(tarifas);
        }
        BigDecimal iva = calcularIva(subtotal, porcentajeIva);
        BigDecimal volumenProducto = request.getLineas().stream()
                .filter(l -> "producto".equals(l.getTipoLinea() != null ? l.getTipoLinea() : "producto"))
                .map(PedidoDirectoRequest.LineaDirectaRequest::getVolumenM3)
                .reduce(BigDecimal.ZERO, BigDecimal::add);

        String usuario = principal != null ? principal.user() : null;
        Pedido pedido = Pedido.builder()
                .folio(generarFolioPedido())
                .cliente(cliente)
                .obra(obra)
                .plantaId(request.getPlantaId())
                .asesor(asesor)
                .volumenSolicitadoM3(volumenProducto)
                .volumenPendienteM3(volumenProducto)
                .tipoServicio(request.getTipoServicio() != null ? request.getTipoServicio() : "directo")
                .fechaProgramada(request.getFechaProgramada())
                .horarioEntrega(request.getHorarioEntrega())
                .elementoConstructivoId(request.getElementoConstructivoId())
                .condicionPago(request.getCondicionPago())
                .diasCredito(request.getDiasCredito())
                .subtotal(subtotal)
                .iva(iva)
                .total(subtotal.add(iva))
                .creadoPorUsuario(usuario)
                .actualizadoPorUsuario(usuario)
                .actualizadoEn(LocalDateTime.now())
                .build();

        Pedido guardado = pedidoRepository.save(pedido);

        List<PedidoDetalle> lineasPedido = new java.util.ArrayList<>(request.getLineas().stream()
                .map(l -> {
                    String tipoLinea = l.getTipoLinea() != null ? l.getTipoLinea() : "producto";
                    BigDecimal precioTotal = l.getPrecioUnitario().multiply(l.getVolumenM3()).setScale(2, RoundingMode.HALF_UP);
                    return PedidoDetalle.builder()
                            .pedido(guardado)
                            .tipoLinea(tipoLinea)
                            .productoId("producto".equals(tipoLinea) ? l.getProductoId() : null)
                            .servicioBombeoId("bombeo".equals(tipoLinea) ? l.getServicioBombeoId() : null)
                            .servicioAdicionalId("servicio_adicional".equals(tipoLinea) ? l.getServicioAdicionalId() : null)
                            .volumenSolicitadoM3(l.getVolumenM3())
                            .volumenPendienteM3(l.getVolumenM3())
                            .precioUnitarioBase(l.getPrecioUnitario())
                            .precioUnitario(l.getPrecioUnitario())
                            .precioTotal(precioTotal)
                            .descripcion(l.getDescripcion())
                            .build();
                })
                .toList());

        if (iva.signum() > 0) {
            lineasPedido.add(PedidoDetalle.builder()
                    .pedido(guardado)
                    .tipoLinea("otro")
                    .volumenSolicitadoM3(BigDecimal.ZERO)
                    .volumenPendienteM3(BigDecimal.ZERO)
                    .precioUnitarioBase(iva)
                    .precioUnitario(iva)
                    .precioTotal(iva)
                    .descripcion("IVA (" + porcentajeIva + "%)")
                    .build());
        }
        pedidoDetalleRepository.saveAll(lineasPedido);

        bitacoraService.registrar("pedido", guardado.getId(), "creacion",
                "Pedido directo creado sin cotizacion de origen", usuario);

        aplicarSaldoAFavorCliente(guardado, lineasPedido, bearerToken);

        return toPedidoResponse(guardado, lineasPedido);
    }

    /** Si el cliente tiene saldo a favor migrado disponible (SaldoInicialCliente), se aplica solo
     * contra este pedido recien creado -- mismo criterio que OrdenCompraService.autorizar hace para
     * proveedores, pero via HTTP porque Cliente/Pedido viven aqui y el saldo vive en
     * finanzas-service. Nunca bloquea la conversion: una falla de red/4xx/5xx aqui solo se registra
     * en el log, el pedido ya quedo creado y confirmado en la misma transaccion de arriba. */
    private void aplicarSaldoAFavorCliente(Pedido pedido, List<PedidoDetalle> lineas, String bearerToken) {
        try {
            BigDecimal montoTotalPedido = lineas.stream().map(PedidoDetalle::getPrecioTotal).reduce(BigDecimal.ZERO, BigDecimal::add);
            finanzasClient.aplicarSaldoAFavorCliente(pedido.getCliente().getId(), pedido.getId(), montoTotalPedido, bearerToken);
        } catch (Exception e) {
            log.warn("No se pudo aplicar el saldo a favor del cliente contra el pedido {}: {}", pedido.getId(), e.getMessage());
        }
    }

    /** Rol que no puede modificar el costo (precioUnitario) del flete por vacio -- puede editar el
     * volumen, pero el precio siempre se fuerza a la tarifa de la planta (se ignora en silencio lo
     * que mande, mismo criterio que Cliente.origenCaptacion="asignado" fuerza 1% de comision). */
    private static final String ROL_ASESOR_COMERCIAL = "Asesor Comercial";

    /**
     * Expande "productos" a las lineas reales a guardar: cada linea 'producto' genera
     * ademas, si aplica, su linea automatica de 'flete_vacio' (capacidadReferenciaM3/
     * precioPorM3Vacio de la planta); las lineas 'bombeo' sin volumen especificado
     * toman el volumen total de las lineas 'producto'. El descuento solo aplica a
     * lineas 'producto' (bombeo/flete_vacio son cargos logisticos, no negociables).
     *
     * porcentajeRecargoForaneo (0 si zonaPrecio=normal) tambien solo aplica a lineas 'producto' --
     * es un recargo sobre EL PRODUCTO por distancia, no sobre servicios logisticos que ya tienen su
     * propia formula basada en distancia/volumen (flete_vacio) o son ajenos a la obra (bombeo
     * rentado). Se aplica al precio ANTES del descuento negociado: precioUnitarioBase * (1 +
     * recargo) = precioUnitario (linea), y precioUnitario * (1 - descuento) * volumen = precioTotal
     * (ver precioConDescuento).
     */
    private List<CotizacionDetalle> calcularLineas(List<CotizacionItemRequest> items, CatalogoClient.PlantaTarifas tarifas, BigDecimal descuento, JwtPrincipal principal, BigDecimal porcentajeRecargoForaneo) {
        BigDecimal factorForaneo = BigDecimal.ONE.add(porcentajeRecargoForaneo.divide(BigDecimal.valueOf(100), 6, RoundingMode.HALF_UP));
        BigDecimal volumenTotalProducto = items.stream()
                .filter(this::esProducto)
                .map(item -> {
                    if (item.getVolumenM3() == null) {
                        throw new IllegalArgumentException("volumenM3 es obligatorio para lineas tipo 'producto'");
                    }
                    return item.getVolumenM3();
                })
                .reduce(BigDecimal.ZERO, BigDecimal::add);

        // El asesor puede editar o borrar la linea de flete_vacio que el sistema sugiere (ver rama
        // "flete_vacio" abajo) -- si el request ya trae una explicita, se respeta tal cual y no se
        // genera ninguna automatica encima (evitaria duplicarla).
        boolean fleteVacioManual = items.stream().anyMatch(item -> "flete_vacio".equals(tipoLinea(item)));

        // Mismo criterio para el vacio de bombeo: si el request ya trae una linea explicita, no se
        // genera ninguna automatica encima.
        boolean vacioBombeoManual = items.stream().anyMatch(item -> "vacio_bombeo".equals(tipoLinea(item)));

        List<CotizacionDetalle> lineas = new java.util.ArrayList<>();
        for (CotizacionItemRequest item : items) {
            String tipo = tipoLinea(item);
            if ("producto".equals(tipo)) {
                if (item.getProductoId() == null) {
                    throw new IllegalArgumentException("productoId es obligatorio para lineas tipo 'producto'");
                }
                BigDecimal volumen = item.getVolumenM3();
                BigDecimal descuentoLinea = item.getPorcentajeDescuentoLinea() != null ? item.getPorcentajeDescuentoLinea() : BigDecimal.ZERO;
                BigDecimal precioBase = item.getPrecioUnitario();
                // precioFijo=true: el asesor ya capturo el precio FINAL a mano (editando la linea) --
                // no se le vuelve a sumar el recargo foraneo encima. El margen (general + de linea)
                // SI se sigue aplicando normal sobre este precio (ver precioConMargen abajo).
                boolean precioFijo = Boolean.TRUE.equals(item.getPrecioFijo());
                BigDecimal precioConForaneo = precioFijo ? precioBase : precioBase.multiply(factorForaneo).setScale(2, RoundingMode.HALF_UP);
                lineas.add(CotizacionDetalle.builder()
                        .tipoLinea("producto")
                        .productoId(item.getProductoId())
                        .volumenM3(volumen)
                        .precioUnitarioBase(precioBase)
                        .precioUnitario(precioConForaneo)
                        .precioTotal(precioConMargen(precioConForaneo, volumen, descuento, descuentoLinea))
                        .porcentajeDescuentoLinea(descuentoLinea)
                        .descripcion(item.getDescripcion())
                        .precioFijo(precioFijo)
                        .build());

                if (!fleteVacioManual) {
                    BigDecimal capacidad = tarifas.getCapacidadReferenciaM3();
                    // Solo se cobra vacio si el pedido completo NO alcanza la capacidad de
                    // referencia (ej. 5m3 de 7m3 -> vacio de 2m3). Un pedido de 20m3 no genera
                    // vacio aunque el ultimo viaje parcial no llene la olla: el cargo es por
                    // pedido chico, no por como se reparta en viajes.
                    if (capacidad != null && capacidad.signum() > 0 && volumen.compareTo(capacidad) < 0) {
                        BigDecimal vacio = capacidad.subtract(volumen);
                        BigDecimal precioVacio = tarifas.getPrecioPorM3Vacio() != null ? tarifas.getPrecioPorM3Vacio() : BigDecimal.ZERO;
                        lineas.add(CotizacionDetalle.builder()
                                .tipoLinea("flete_vacio")
                                .volumenM3(vacio)
                                .precioUnitarioBase(precioVacio)
                                .precioUnitario(precioVacio)
                                .precioTotal(vacio.multiply(precioVacio).setScale(2, RoundingMode.HALF_UP))
                                .descripcion("MINIMO DE VACIO")
                                .build());
                    }
                }
            } else if ("bombeo".equals(tipo)) {
                BigDecimal volumen = item.getVolumenM3() != null ? item.getVolumenM3() : volumenTotalProducto;
                lineas.add(CotizacionDetalle.builder()
                        .tipoLinea("bombeo")
                        .servicioBombeoId(item.getServicioBombeoId())
                        .volumenM3(volumen)
                        .precioUnitarioBase(item.getPrecioUnitario())
                        .precioUnitario(item.getPrecioUnitario())
                        .precioTotal(volumen.multiply(item.getPrecioUnitario()).setScale(2, RoundingMode.HALF_UP))
                        .descripcion(item.getDescripcion() != null ? item.getDescripcion() : "Bombeo")
                        .build());

                if (!vacioBombeoManual) {
                    BigDecimal minimoBombeo = tarifas.getCapacidadMinimaBombeoM3();
                    // Mismo criterio que flete por vacio: si el servicio de bombeo pide menos m3
                    // que el minimo de la planta, se cobra el faltante como "vacio de bombeo".
                    if (minimoBombeo != null && minimoBombeo.signum() > 0 && volumen.compareTo(minimoBombeo) < 0) {
                        BigDecimal vacio = minimoBombeo.subtract(volumen);
                        BigDecimal precioVacioBombeo = tarifas.getPrecioPorM3VacioBombeo() != null ? tarifas.getPrecioPorM3VacioBombeo() : BigDecimal.ZERO;
                        lineas.add(CotizacionDetalle.builder()
                                .tipoLinea("vacio_bombeo")
                                .volumenM3(vacio)
                                .precioUnitarioBase(precioVacioBombeo)
                                .precioUnitario(precioVacioBombeo)
                                .precioTotal(vacio.multiply(precioVacioBombeo).setScale(2, RoundingMode.HALF_UP))
                                .descripcion("MINIMO DE BOMBEO")
                                .build());
                    }
                }
            } else if ("servicio_adicional".equals(tipo)) {
                // Flete, mano de obra, etc. -- catalogo-service/servicios_adicionales. volumenM3
                // aqui representa la CANTIDAD en la unidad de medida propia del servicio (pieza,
                // hora, viaje, etc.), no necesariamente m3; mismo manejo que "otro" pero con un
                // servicioAdicionalId real detras para trazabilidad.
                if (item.getVolumenM3() == null) {
                    throw new IllegalArgumentException("volumenM3 es obligatorio para lineas tipo 'servicio_adicional'");
                }
                BigDecimal cantidad = item.getVolumenM3();
                lineas.add(CotizacionDetalle.builder()
                        .tipoLinea("servicio_adicional")
                        .servicioAdicionalId(item.getServicioAdicionalId())
                        .volumenM3(cantidad)
                        .precioUnitarioBase(item.getPrecioUnitario())
                        .precioUnitario(item.getPrecioUnitario())
                        .precioTotal(cantidad.multiply(item.getPrecioUnitario()).setScale(2, RoundingMode.HALF_UP))
                        .descripcion(item.getDescripcion() != null ? item.getDescripcion() : "Servicio adicional")
                        .build());
            } else if ("flete_vacio".equals(tipo)) {
                // El asesor edito (o creo a mano) esta linea -- se respeta el volumen/precio que
                // mande, completando con el default de la planta solo lo que falte (mismo
                // criterio que bombeo). Excepcion: Asesor Comercial no puede tocar el costo, el
                // precio siempre es la tarifa de la planta sin importar lo que haya mandado.
                BigDecimal precioVacioDefault = tarifas.getPrecioPorM3Vacio() != null ? tarifas.getPrecioPorM3Vacio() : BigDecimal.ZERO;
                BigDecimal volumen = item.getVolumenM3() != null ? item.getVolumenM3() : BigDecimal.ZERO;
                boolean esAsesorComercial = principal != null && ROL_ASESOR_COMERCIAL.equals(principal.rol());
                BigDecimal precioUnitario = !esAsesorComercial && item.getPrecioUnitario() != null
                        ? item.getPrecioUnitario()
                        : precioVacioDefault;
                lineas.add(CotizacionDetalle.builder()
                        .tipoLinea("flete_vacio")
                        .volumenM3(volumen)
                        .precioUnitarioBase(precioUnitario)
                        .precioUnitario(precioUnitario)
                        .precioTotal(volumen.multiply(precioUnitario).setScale(2, RoundingMode.HALF_UP))
                        .descripcion(item.getDescripcion() != null ? item.getDescripcion() : "MINIMO DE VACIO")
                        .build());
            } else if ("vacio_bombeo".equals(tipo)) {
                // Mismo criterio que flete_vacio manual: se respeta el volumen/precio que mande el
                // asesor, con el default de la planta como fallback. Asesor Comercial tampoco puede
                // tocar el costo de esta linea.
                BigDecimal precioVacioBombeoDefault = tarifas.getPrecioPorM3VacioBombeo() != null ? tarifas.getPrecioPorM3VacioBombeo() : BigDecimal.ZERO;
                BigDecimal volumen = item.getVolumenM3() != null ? item.getVolumenM3() : BigDecimal.ZERO;
                boolean esAsesorComercial = principal != null && ROL_ASESOR_COMERCIAL.equals(principal.rol());
                BigDecimal precioUnitario = !esAsesorComercial && item.getPrecioUnitario() != null
                        ? item.getPrecioUnitario()
                        : precioVacioBombeoDefault;
                lineas.add(CotizacionDetalle.builder()
                        .tipoLinea("vacio_bombeo")
                        .volumenM3(volumen)
                        .precioUnitarioBase(precioUnitario)
                        .precioUnitario(precioUnitario)
                        .precioTotal(volumen.multiply(precioUnitario).setScale(2, RoundingMode.HALF_UP))
                        .descripcion(item.getDescripcion() != null ? item.getDescripcion() : "MINIMO DE BOMBEO")
                        .build());
            } else {
                if (item.getVolumenM3() == null) {
                    throw new IllegalArgumentException("volumenM3 es obligatorio para lineas tipo '" + tipo + "'");
                }
                lineas.add(CotizacionDetalle.builder()
                        .tipoLinea(tipo)
                        .volumenM3(item.getVolumenM3())
                        .precioUnitarioBase(item.getPrecioUnitario())
                        .precioUnitario(item.getPrecioUnitario())
                        .precioTotal(item.getVolumenM3().multiply(item.getPrecioUnitario()).setScale(2, RoundingMode.HALF_UP))
                        .descripcion(item.getDescripcion())
                        .build());
            }
        }
        return lineas;
    }

    private String tipoLinea(CotizacionItemRequest item) {
        return item.getTipoLinea() != null && !item.getTipoLinea().isBlank() ? item.getTipoLinea() : "producto";
    }

    private boolean esProducto(CotizacionItemRequest item) {
        return "producto".equals(tipoLinea(item));
    }

    /** Descuento general (cabecera) y descuento de linea se combinan multiplicativamente (igual que
     * "10% de descuento y luego 5% extra sobre lo ya rebajado" en retail) -- no aditivo, para que
     * nunca se pueda pasar de 100% combinando ambos por accidente. */
    /** "Descuento" ahora se captura y valida como % de MARGEN, no como descuento multiplicativo
     * directo (pedido explicito 2026-11-21): precio_final = precio_unitario / (1 - margen/100).
     * Negativo = rebaja el precio (lo que antes era "descuento"), positivo = lo aumenta (markup).
     * Las dos "capas" (general + extra por linea) se componen dividiendo una tras otra -- mismo
     * criterio que antes se multiplicaban factorGeneral*factorLinea. Los campos/columnas siguen
     * llamandose porcentajeDescuento/porcentajeDescuentoLinea (mismo campo, ver validarDescuento),
     * solo cambio la formula que se les aplica. */
    /** Redondea el precio unitario CON margen a centavos antes de multiplicar por volumen (no al
     * reves) -- si se redondeara solo el total final, el precio unitario mostrado en el frontend
     * (derivado de total/volumen, tambien redondeado a centavos para mostrarse) podia no
     * reproducir ese mismo total al multiplicarlo de vuelta (ej. $2,352.50/m3 x 5 m3 = $11,762.50
     * en pantalla, pero el total guardado daba $11,762.48 -- reportado por el usuario 2026-11-30).
     * Rondando primero el unitario, "precio unitario x volumen" siempre cuadra con el total. */
    private BigDecimal precioConMargen(BigDecimal precioUnitario, BigDecimal volumen, BigDecimal margen, BigDecimal margenLinea) {
        BigDecimal divisorGeneral = BigDecimal.ONE.subtract(margen.divide(BigDecimal.valueOf(100), 6, RoundingMode.HALF_UP));
        BigDecimal divisorLinea = BigDecimal.ONE.subtract(margenLinea.divide(BigDecimal.valueOf(100), 6, RoundingMode.HALF_UP));
        BigDecimal precioUnitarioConMargen = precioUnitario
                .divide(divisorGeneral, 10, RoundingMode.HALF_UP)
                .divide(divisorLinea, 10, RoundingMode.HALF_UP)
                .setScale(2, RoundingMode.HALF_UP);
        return precioUnitarioConMargen.multiply(volumen).setScale(2, RoundingMode.HALF_UP);
    }

    /** "Cuantos m3 en total esta solicitando el cliente" = solo lineas de producto (bombeo/flete_vacio son cargos, no concreto). */
    private BigDecimal volumenTotalProducto(List<CotizacionDetalle> lineas) {
        return lineas.stream()
                .filter(l -> "producto".equals(l.getTipoLinea()))
                .map(CotizacionDetalle::getVolumenM3)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    private BigDecimal precioTotalLineas(List<CotizacionDetalle> lineas) {
        return lineas.stream().map(CotizacionDetalle::getPrecioTotal).reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    private BigDecimal precioUnitarioPrimerProducto(List<CotizacionDetalle> lineas) {
        return lineas.stream()
                .filter(l -> "producto".equals(l.getTipoLinea()))
                .findFirst()
                .map(CotizacionDetalle::getPrecioUnitario)
                .orElse(BigDecimal.ZERO);
    }

    /** Rango habilitado segun quien cotiza. El valor capturado es % de MARGEN, no descuento directo
     * (ver precioConMargen): negativo rebaja el precio, positivo lo aumenta (markup). Las
     * propiedades negocio.descuento.* siguen expresando "cuantos puntos de descuento se permiten
     * sin autorizacion especial" (ej. max-sin-factura=6 = "hasta 6% de descuento"), asi que el
     * rango de margen permitido es el espejo negativo de ese rango: [-max, -min]. Si el usuario
     * tiene el rol "Asesor Comercial" (interno o externo, sin distincion), aplica un rango unico
     * [-descuentoMaxAsesor, -descuentoMinAsesor] (default -10% a -5%), sin importar
     * requiereFactura/formaPago. Para cualquier otro rol (ej. Call Center) se mantiene el rango
     * previo segun requiereFactura: sin factura [-descuentoMaxSinFactura, -descuentoMinSinFactura]
     * (default -6% a 0%), con factura [-descuentoMaxConFactura, -descuentoMinConFactura] (default
     * -11% a -8%). Cualquier margen positivo (markup) cae fuera de los 3 rangos por definicion.
     * Salirse del rango que corresponda (por arriba O por abajo) requiere el permiso
     * cotizaciones.aplicar_descuento_especial. */
    private void validarDescuento(BigDecimal descuento, Boolean requiereFactura, JwtPrincipal principal) {
        BigDecimal valor = descuento != null ? descuento : BigDecimal.ZERO;

        if (valor.compareTo(BigDecimal.valueOf(100)) >= 0) {
            throw new IllegalArgumentException("El margen no puede ser mayor o igual a 100% (precio_unitario / (1 - margen/100) quedaria indefinido o negativo)");
        }

        boolean esAsesorComercial = principal != null && ROL_ASESOR_COMERCIAL.equals(principal.rol());

        BigDecimal maxDescuento;
        BigDecimal minDescuento;
        String etiquetaRango;
        if (esAsesorComercial) {
            minDescuento = descuentoMinAsesor;
            maxDescuento = descuentoMaxAsesor;
            etiquetaRango = "para asesores comerciales";
        } else {
            boolean factura = Boolean.TRUE.equals(requiereFactura);
            minDescuento = factura ? descuentoMinConFactura : descuentoMinSinFactura;
            maxDescuento = factura ? descuentoMaxConFactura : descuentoMaxSinFactura;
            etiquetaRango = "para cotizaciones " + (factura ? "con" : "sin") + " factura";
        }
        BigDecimal min = maxDescuento.negate();
        BigDecimal max = minDescuento.negate();

        boolean fueraDeRango = valor.compareTo(min) < 0 || valor.compareTo(max) > 0;
        if (fueraDeRango && (principal == null || !principal.tienePermiso("cotizaciones.aplicar_descuento_especial"))) {
            throw new AccessDeniedException("El margen de " + valor + "% esta fuera del rango permitido (" + min + "% - " + max
                    + "%) " + etiquetaRango + "; se requiere el permiso cotizaciones.aplicar_descuento_especial");
        }
    }

    /** Cualquier margen de linea (aparte del general ya validado en validarDescuento) requiere el
     * mismo permiso especial -- si no, seria una forma trivial de saltarse el rango de margen
     * general ya negociado agregando un ajuste extra por producto sin control. Antes solo se
     * revisaba el signo positivo (descuento > 0); ahora cualquier valor distinto de cero (rebaja O
     * markup extra por linea) requiere el permiso. */
    private void validarDescuentosLinea(List<CotizacionItemRequest> items, JwtPrincipal principal) {
        if (items == null) return;
        for (CotizacionItemRequest item : items) {
            BigDecimal margenLinea = item.getPorcentajeDescuentoLinea();
            if (margenLinea != null && margenLinea.compareTo(BigDecimal.valueOf(100)) >= 0) {
                throw new IllegalArgumentException("El margen de linea no puede ser mayor o igual a 100%");
            }
        }
        boolean tieneDescuentoLinea = items.stream()
                .anyMatch(item -> item.getPorcentajeDescuentoLinea() != null && item.getPorcentajeDescuentoLinea().compareTo(BigDecimal.ZERO) != 0);
        if (tieneDescuentoLinea && (principal == null || !principal.tienePermiso("cotizaciones.aplicar_descuento_especial"))) {
            throw new AccessDeniedException("Aplicar un margen extra por producto requiere el permiso cotizaciones.aplicar_descuento_especial");
        }
    }

    /** Distancia real por carretera obra->planta, solo si ambas ubicaciones se conocen (ver
     * GoogleMapsClient) -- nunca lanza, si falla algo regresa null y la cotizacion se guarda igual. */
    private BigDecimal calcularDistanciaKm(Obra obra, CatalogoClient.PlantaTarifas tarifas) {
        if (obra == null || tarifas == null) return null;
        return googleMapsClient.calcularDistanciaKm(obra.getLatitud(), obra.getLongitud(), tarifas.getLatitud(), tarifas.getLongitud());
    }

    private record ZonaPrecio(String zona, BigDecimal porcentajeRecargo) {
    }

    private static final String ZONA_NORMAL = "normal";
    private static final String ZONA_FORANEO_1 = "foraneo_1";
    private static final String ZONA_FORANEO_2 = "foraneo_2";

    /**
     * Zona de precio foraneo segun distanciaKm (ver negocio.precio-foraneo.* en
     * application.properties): hasta umbralForaneo1Km = normal (sin recargo); mas de
     * umbralForaneo1Km y hasta umbralForaneo2Km = foraneo_1; mas de umbralForaneo2Km = foraneo_2.
     *
     * Si distanciaKm es null (obra sin coordenadas, planta sin coordenadas, o fallo la llamada a
     * Google Maps -- ver calcularDistanciaKm/GoogleMapsClient) se asume "normal" sin recargo: no
     * se penaliza al cliente por una limitacion del sistema para calcular la ruta. El aviso de que
     * la zona es un default (no una distancia confirmada) es el propio distanciaKm=null en la
     * respuesta -- el frontend debe tratar distanciaKm=null+zonaPrecio=normal como "no confirmado",
     * distinto de una obra que de verdad esta a <= 40km con distancia ya calculada.
     */
    private ZonaPrecio resolverZonaPrecio(BigDecimal distanciaKm) {
        if (distanciaKm == null) {
            return new ZonaPrecio(ZONA_NORMAL, BigDecimal.ZERO);
        }
        if (distanciaKm.compareTo(umbralForaneo1Km) <= 0) {
            return new ZonaPrecio(ZONA_NORMAL, BigDecimal.ZERO);
        }
        if (distanciaKm.compareTo(umbralForaneo2Km) <= 0) {
            return new ZonaPrecio(ZONA_FORANEO_1, porcentajeForaneo1);
        }
        return new ZonaPrecio(ZONA_FORANEO_2, porcentajeForaneo2);
    }

    /** Tasa de IVA configurada en la planta (Planta.porcentajeIva, catalogo-service) -- puede
     * variar por planta, por eso no es una constante del sistema. 0 si la planta no trae el dato
     * (nunca deberia pasar, tiene default 16 desde el modelo, pero por si acaso). */
    private BigDecimal porcentajeIvaDePlanta(CatalogoClient.PlantaTarifas tarifas) {
        return tarifas != null && tarifas.getPorcentajeIva() != null ? tarifas.getPorcentajeIva() : BigDecimal.ZERO;
    }

    private BigDecimal calcularIva(BigDecimal subtotal, BigDecimal porcentajeIva) {
        if (porcentajeIva == null) return BigDecimal.ZERO;
        return subtotal.multiply(porcentajeIva).divide(BigDecimal.valueOf(100), 2, RoundingMode.HALF_UP);
    }

    private String generarFolio() {
        String base = "COT-" + LocalDate.now().format(DateTimeFormatter.ofPattern("yyyyMMdd"));
        long secuencia = cotizacionRepository.count() + 1;
        String folio;
        do {
            folio = base + "-" + String.format("%04d", secuencia++);
        } while (cotizacionRepository.existsByFolio(folio));
        return folio;
    }

    private String generarFolioPedido() {
        String base = "PED-" + LocalDate.now().format(DateTimeFormatter.ofPattern("yyyyMMdd"));
        long secuencia = pedidoRepository.count() + 1;
        String folio;
        do {
            folio = base + "-" + String.format("%04d", secuencia++);
        } while (pedidoRepository.existsByFolio(folio));
        return folio;
    }

    protected Cotizacion buscarOFallar(Long id) {
        return cotizacionRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Cotizacion no encontrada: " + id));
    }

    /** Igual que buscarOFallar, pero valida que la cotizacion sea del Asesor Comercial autenticado
     * -- 404 (no 403) para no revelar que la cotizacion existe pero es de otro asesor. */
    protected Cotizacion buscarPropiaOFallar(Long id, JwtPrincipal principal) {
        Cotizacion cotizacion = buscarOFallar(id);
        if (esAsesorComercial(principal)) {
            Long miAsesorId = miAsesor(principal).getId();
            AsesorComercial asesor = cotizacion.getAsesor();
            if (asesor == null || !asesor.getId().equals(miAsesorId)) {
                throw new ResourceNotFoundException("Cotizacion no encontrada: " + id);
            }
        }
        return cotizacion;
    }

    private boolean esAsesorComercial(JwtPrincipal principal) {
        return principal != null && "Asesor Comercial".equals(principal.rol());
    }

    private AsesorComercial miAsesor(JwtPrincipal principal) {
        return asesorService.buscarPorUsuarioId(principal.usuarioId())
                .orElseThrow(() -> new ResourceNotFoundException(
                        "El usuario " + principal.usuarioId() + " no tiene un asesor comercial asociado"));
    }

    private ContactoCliente buscarContactoOFallar(Long id) {
        return contactoClienteRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Contacto no encontrado: " + id));
    }

    private CotizacionResponse toResponse(Cotizacion cotizacion) {
        return CotizacionResponse.builder()
                .id(cotizacion.getId())
                .folio(cotizacion.getFolio())
                .clienteId(cotizacion.getCliente() != null ? cotizacion.getCliente().getId() : null)
                .clienteNombre(cotizacion.getCliente() != null ? cotizacion.getCliente().getNombre() : cotizacion.getClienteNombreLibre())
                .clienteNombreLibre(cotizacion.getClienteNombreLibre())
                .obraId(cotizacion.getObra() != null ? cotizacion.getObra().getId() : null)
                .obraNombre(cotizacion.getObra() != null ? cotizacion.getObra().getNombre() : cotizacion.getObraNombreLibre())
                .obraNombreLibre(cotizacion.getObraNombreLibre())
                .contactoId(cotizacion.getContacto() != null ? cotizacion.getContacto().getId() : null)
                .plantaId(cotizacion.getPlantaId())
                .asesorId(cotizacion.getAsesor() != null ? cotizacion.getAsesor().getId() : null)
                .asesorNombre(cotizacion.getAsesor() != null ? cotizacion.getAsesor().getNombre() : null)
                .volumenM3(cotizacion.getVolumenM3())
                .tipoServicio(cotizacion.getTipoServicio())
                .fechaSuministroEstimada(cotizacion.getFechaSuministroEstimada())
                .horarioEntrega(cotizacion.getHorarioEntrega())
                .elementoConstructivoId(cotizacion.getElementoConstructivoId())
                .distanciaKm(cotizacion.getDistanciaKm())
                .zonaPrecio(cotizacion.getZonaPrecio())
                .porcentajeRecargoForaneo(cotizacion.getPorcentajeRecargoForaneo())
                .formaPago(cotizacion.getFormaPago())
                .requiereFactura(cotizacion.getRequiereFactura())
                .porcentajeDescuento(cotizacion.getPorcentajeDescuento())
                .precioUnitario(cotizacion.getPrecioUnitario())
                .precioUnitarioConDescuento(cotizacion.getPrecioUnitario()
                        .multiply(BigDecimal.ONE.subtract(cotizacion.getPorcentajeDescuento().divide(BigDecimal.valueOf(100), 6, RoundingMode.HALF_UP)))
                        .setScale(2, RoundingMode.HALF_UP))
                .subtotal(cotizacion.getSubtotal())
                .iva(cotizacion.getIva())
                .porcentajeIva(cotizacion.getPorcentajeIva())
                .montoTotal(cotizacion.getPrecioTotal())
                .estatus(cotizacion.getEstatus())
                .cotizacionOrigenId(cotizacion.getCotizacionOrigen() != null ? cotizacion.getCotizacionOrigen().getId() : null)
                .observaciones(cotizacion.getObservaciones())
                .createdAt(cotizacion.getCreatedAt())
                .creadoPorUsuario(cotizacion.getCreadoPorUsuario())
                .actualizadoPorUsuario(cotizacion.getActualizadoPorUsuario())
                .actualizadoEn(cotizacion.getActualizadoEn())
                .productos(cotizacionDetalleRepository.findByCotizacionId(cotizacion.getId()).stream()
                        .map(this::toItemResponse).toList())
                .condiciones(parseCondiciones(cotizacion.getCondicionesSnapshot()))
                .build();
    }

    private CotizacionItemResponse toItemResponse(CotizacionDetalle linea) {
        return CotizacionItemResponse.builder()
                .id(linea.getId())
                .tipoLinea(linea.getTipoLinea())
                .productoId(linea.getProductoId())
                .servicioBombeoId(linea.getServicioBombeoId())
                .servicioAdicionalId(linea.getServicioAdicionalId())
                .volumenM3(linea.getVolumenM3())
                .precioUnitarioBase(linea.getPrecioUnitarioBase())
                .precioUnitario(linea.getPrecioUnitario())
                .precioTotal(linea.getPrecioTotal())
                .porcentajeDescuentoLinea(linea.getPorcentajeDescuentoLinea())
                .descripcion(linea.getDescripcion())
                .precioFijo(linea.getPrecioFijo())
                .build();
    }

    private PedidoResponse toPedidoResponse(Pedido pedido, List<PedidoDetalle> lineas) {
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
                .formaPago(pedido.getCotizacion() != null ? pedido.getCotizacion().getFormaPago() : null)
                .montoTotal(montoTotal)
                .subtotal(pedido.getSubtotal())
                .iva(pedido.getIva())
                .total(pedido.getTotal())
                .condicionPago(pedido.getCondicionPago())
                .diasCredito(pedido.getDiasCredito())
                .estatusPagoAutorizacion(pedido.getEstatusPagoAutorizacion())
                .estatusLogisticaAutorizacion(pedido.getEstatusLogisticaAutorizacion())
                .estatusGeneral(pedido.getEstatusGeneral())
                .motivoRechazo(pedido.getMotivoRechazo())
                .createdAt(pedido.getCreatedAt())
                .creadoPorUsuario(pedido.getCreadoPorUsuario())
                .actualizadoPorUsuario(pedido.getActualizadoPorUsuario())
                .actualizadoEn(pedido.getActualizadoEn())
                .condiciones(parseCondiciones(pedido.getCondicionesSnapshot()))
                .productos(lineas.stream().map(linea -> PedidoItemResponse.builder()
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
                        .build()).toList())
                .build();
    }

    private record CondicionesResueltas(Long tipoCondicionId, String snapshotJson) {
        private static final CondicionesResueltas VACIAS = new CondicionesResueltas(null, null);
    }

    /**
     * Resuelve el tipo de condicion a usar (el pedido explicitamente, o el predeterminado activo si
     * no se pidio ninguno) y arma el snapshot JSON que se congela en la cotizacion -- solo con las
     * condiciones SELECCIONADAS, en orden. Si no se pidio tipoCondicionId y tampoco hay ningun tipo
     * predeterminado activo en catalogo-service, la cotizacion queda sin hoja de condiciones (nunca
     * se bloquea el guardado por esto). bearerToken debe incluir el prefijo "Bearer ".
     */
    private CondicionesResueltas resolverCondiciones(Long tipoCondicionIdSolicitado, String bearerToken) {
        CatalogoClient.TipoCondicionInfo tipo;
        if (tipoCondicionIdSolicitado != null) {
            tipo = catalogoClient.obtenerTipoCondicion(tipoCondicionIdSolicitado, bearerToken);
            if (tipo == null) {
                throw new IllegalArgumentException("tipoCondicionId invalido: " + tipoCondicionIdSolicitado);
            }
            if (!Boolean.TRUE.equals(tipo.getActivo())) {
                throw new IllegalArgumentException("El tipo de condición '" + tipo.getNombre() + "' no está activo");
            }
        } else {
            tipo = catalogoClient.listarTiposCondicionActivos(bearerToken).stream()
                    .filter(t -> Boolean.TRUE.equals(t.getPredeterminado()))
                    .findFirst()
                    .orElse(null);
            if (tipo == null) {
                return CondicionesResueltas.VACIAS;
            }
        }

        CondicionesSnapshotResponse snapshot = CondicionesSnapshotResponse.builder()
                .tipoCondicionId(tipo.getId())
                .nombre(tipo.getNombre())
                .aviso(tipo.getAviso())
                .numerarApartados(tipo.getNumerarApartados())
                .apartados(tipo.getApartados() == null ? List.of() : tipo.getApartados().stream()
                        .map(a -> CondicionesSnapshotResponse.ApartadoSnapshot.builder()
                                .titulo(a.getTitulo())
                                .estilo(a.getEstilo())
                                .condiciones(a.getCondiciones() == null ? List.of() : a.getCondiciones().stream()
                                        .filter(c -> Boolean.TRUE.equals(c.getSeleccionada()))
                                        .map(c -> CondicionesSnapshotResponse.CondicionSnapshot.builder().texto(c.getTexto()).build())
                                        .toList())
                                .build())
                        .toList())
                .build();

        try {
            return new CondicionesResueltas(tipo.getId(), objectMapper.writeValueAsString(snapshot));
        } catch (Exception e) {
            throw new IllegalStateException("No se pudo generar el snapshot de condiciones", e);
        }
    }

    private CondicionesSnapshotResponse parseCondiciones(String snapshotJson) {
        if (snapshotJson == null || snapshotJson.isBlank()) return null;
        try {
            return objectMapper.readValue(snapshotJson, CondicionesSnapshotResponse.class);
        } catch (Exception e) {
            log.warn("No se pudo deserializar el snapshot de condiciones: {}", e.getMessage());
            return null;
        }
    }
}
