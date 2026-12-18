package mx.fnconcretos.comercial.controller;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import mx.fnconcretos.comercial.dto.request.AjustarVolumenPedidoRequest;
import mx.fnconcretos.comercial.dto.request.CambiarIvaPedidoRequest;
import mx.fnconcretos.comercial.dto.request.CambiarObraPedidoRequest;
import mx.fnconcretos.comercial.dto.request.CambiarPlantaPedidoRequest;
import mx.fnconcretos.comercial.dto.request.CambiarProductoPedidoRequest;
import mx.fnconcretos.comercial.dto.request.CancelarPedidoRequest;
import mx.fnconcretos.comercial.dto.request.EnviarWhatsAppDestinatariosRequest;
import mx.fnconcretos.comercial.dto.request.PedidoDirectoRequest;
import mx.fnconcretos.comercial.dto.request.PedidoUpdateRequest;
import mx.fnconcretos.comercial.dto.request.RegistrarEntregaRequest;
import mx.fnconcretos.comercial.dto.response.AvancePedidoResponse;
import mx.fnconcretos.comercial.dto.response.BitacoraEventoResponse;
import mx.fnconcretos.comercial.dto.response.PedidoResponse;
import mx.fnconcretos.comercial.dto.response.WhatsAppEnvioDestinatariosResponse;
import mx.fnconcretos.comercial.dto.response.WhatsAppEnvioResponse;
import mx.fnconcretos.comercial.security.JwtPrincipal;
import mx.fnconcretos.comercial.service.BitacoraService;
import mx.fnconcretos.comercial.service.CotizacionService;
import mx.fnconcretos.comercial.service.PedidoService;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import org.springframework.format.annotation.DateTimeFormat;

import java.time.LocalDate;
import java.util.List;

@RestController
@RequestMapping("/pedidos")
@RequiredArgsConstructor
@SecurityRequirement(name = "bearerAuth")
@Tag(name = "pedido-controller", description = "Pedidos formales generados a partir de una cotizacion, sujetos a autorizacion de pago y logistica")
public class PedidoController {

    private final PedidoService pedidoService;
    private final BitacoraService bitacoraService;
    private final CotizacionService cotizacionService;

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "Crear un pedido directo, sin pasar por una cotizacion previa. Si se manda cotizacionId, "
            + "toma cliente/obra/planta/lineas/precios de esa cotizacion (igual que /cotizaciones/{id}/convertir-pedido); "
            + "si se omite, captura cliente/planta/lineas con precio manual (sin el motor de margen/flete automatico "
            + "de Cotizacion).")
    public PedidoResponse crearDirecto(@Valid @RequestBody PedidoDirectoRequest request, @AuthenticationPrincipal JwtPrincipal principal,
                                        @RequestHeader(HttpHeaders.AUTHORIZATION) String authorization) {
        return cotizacionService.crearPedidoDirecto(request, principal, authorization);
    }

    @GetMapping
    @Operation(summary = "Buscar pedidos por cliente, planta, asesor, estatus general, folio (q, coincidencia parcial) "
            + "o cotizacionId (el pedido generado por esa cotizacion, si existe -- para el enlace 'Ver pedido' desde la "
            + "ficha de una cotizacion ya convertida). "
            + "desde/hasta filtran por fechaProgramada (para el informe de pedidos y ventas por periodo de Direccion). "
            + "tipoServicio (directo|bomba|olla) para encontrar pedidos de renta, ej. al dar de alta un arrendamiento de bomba u olla.")
    public List<PedidoResponse> listar(@RequestParam(required = false) Long clienteId,
                                        @RequestParam(required = false) String estatusGeneral,
                                        @RequestParam(required = false) String q,
                                        @RequestParam(required = false) Long plantaId,
                                        @RequestParam(required = false) Long asesorId,
                                        @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate desde,
                                        @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate hasta,
                                        @RequestParam(required = false) String tipoServicio,
                                        @RequestParam(required = false) Long cotizacionId,
                                        @AuthenticationPrincipal JwtPrincipal principal) {
        return pedidoService.listar(clienteId, estatusGeneral, q, plantaId, asesorId, desde, hasta, tipoServicio, cotizacionId, principal);
    }

    @GetMapping("/{id}")
    @Operation(summary = "Obtener detalle de un pedido")
    public PedidoResponse obtener(@PathVariable Long id) {
        return pedidoService.obtener(id);
    }

    @PutMapping("/{id}")
    @Operation(summary = "Actualizar un pedido. Mientras esta pendiente de autorizacion admite todos los campos "
            + "(fechaProgramada, volumenSolicitadoM3, condicionPago, diasCredito, horarioEntrega, "
            + "elementoConstructivoId); ya autorizado/programado/parcial solo admite los de logistica "
            + "(fechaProgramada, horarioEntrega, elementoConstructivoId) -- 409 si se manda otro campo o si "
            + "ya esta completo/cancelado/rechazado")
    public PedidoResponse actualizar(@PathVariable Long id, @Valid @RequestBody PedidoUpdateRequest request,
                                      @AuthenticationPrincipal JwtPrincipal principal) {
        return pedidoService.actualizar(id, request, principal);
    }

    @GetMapping("/{id}/avance")
    @Operation(summary = "Avance del pedido: estatus general y autorizaciones registradas")
    public AvancePedidoResponse avance(@PathVariable Long id) {
        return pedidoService.avance(id);
    }

    @PatchMapping("/{id}/registrar-entrega")
    @Operation(summary = "Acumular el volumen entregado de una remision y avanzar estatusGeneral a parcial/completo. "
            + "Uso interno: lo invoca operaciones-service al firmar una remision, no pensado para llamarse desde la UI directamente.")
    public PedidoResponse registrarEntrega(@PathVariable Long id, @Valid @RequestBody RegistrarEntregaRequest request,
                                            @RequestHeader(HttpHeaders.AUTHORIZATION) String authorization) {
        return pedidoService.registrarEntrega(id, request, authorization);
    }

    @PatchMapping("/{id}/revertir-entrega")
    @Operation(summary = "Restar el volumen entregado de una remision que se cancelo despues de haber quedado 'entregado' "
            + "(regresa estatusGeneral de completo a parcial si hiciera falta). "
            + "Uso interno: lo invoca operaciones-service al cancelar una remision, no pensado para llamarse desde la UI directamente.")
    public PedidoResponse revertirEntrega(@PathVariable Long id, @Valid @RequestBody RegistrarEntregaRequest request,
                                           @RequestHeader(HttpHeaders.AUTHORIZATION) String authorization) {
        return pedidoService.revertirEntrega(id, request, authorization);
    }

    @PatchMapping("/{id}/detalle/{detalleId}/ajustar-volumen")
    @PreAuthorize("hasAuthority('pedidos.ajustar_volumen')")
    @Operation(summary = "Ajustar el volumen (y por lo tanto el precioTotal) de una linea de producto del pedido -- "
            + "ej. el cliente pide mas o menos m3 en la ultima remision que aun va a salir. Nunca permite bajar de "
            + "lo ya entregado. No vuelve a pedir autorizacion de pago aunque el monto suba.")
    public PedidoResponse ajustarVolumen(@PathVariable Long id, @PathVariable Long detalleId,
                                          @Valid @RequestBody AjustarVolumenPedidoRequest request,
                                          @AuthenticationPrincipal JwtPrincipal principal) {
        return pedidoService.ajustarVolumen(id, detalleId, request, principal);
    }

    @PatchMapping("/{id}/cancelar")
    @PreAuthorize("hasAuthority('pedidos.cancelar')")
    @Operation(summary = "Cancelar un pedido -- solo mientras operaciones-service no le tenga ninguna remision "
            + "activa (una ya cancelada no cuenta). 409 si tiene alguna remision no cancelada, o si ya estaba cancelado.")
    public PedidoResponse cancelar(@PathVariable Long id, @RequestBody(required = false) CancelarPedidoRequest request,
                                    @AuthenticationPrincipal JwtPrincipal principal,
                                    @RequestHeader(HttpHeaders.AUTHORIZATION) String authorization) {
        return pedidoService.cancelar(id, request, principal, authorization);
    }

    @PatchMapping("/{id}/detalle/{detalleId}/cambiar-producto")
    @Operation(summary = "Cambiar el producto (ej. resistencia) de una linea del pedido -- cada resistencia es un "
            + "producto distinto en el catalogo. Solo permitido mientras la linea no tenga nada entregado "
            + "(antes de que salga la primera remision).")
    public PedidoResponse cambiarProducto(@PathVariable Long id, @PathVariable Long detalleId,
                                           @Valid @RequestBody CambiarProductoPedidoRequest request,
                                           @AuthenticationPrincipal JwtPrincipal principal) {
        return pedidoService.cambiarProducto(id, detalleId, request, principal);
    }

    @DeleteMapping("/{id}/detalle/{detalleId}")
    @PreAuthorize("hasAuthority('pedidos.eliminar_linea')")
    @Operation(summary = "Elimina por completo una linea del pedido (producto o servicio) y recalcula subtotal/iva/"
            + "total -- requiere permiso pedidos.eliminar_linea (por ahora solo Direccion/Supervisor). Solo mientras "
            + "la linea no tenga nada entregado y no sea la unica linea real del pedido.")
    public PedidoResponse eliminarLinea(@PathVariable Long id, @PathVariable Long detalleId,
                                         @AuthenticationPrincipal JwtPrincipal principal) {
        return pedidoService.eliminarLinea(id, detalleId, principal);
    }

    @PatchMapping("/{id}/recalcular-totales")
    @PreAuthorize("hasAuthority('pedidos.ajustar_iva')")
    @Operation(summary = "Recalcular subtotal/iva/total del pedido desde la suma real de sus lineas actuales",
            description = "Herramienta de correccion para un pedido cuyo header (subtotal/total) quedo desincronizado "
                    + "de sus lineas -- ej. por el bug historico de cambiar-producto (ya corregido hacia adelante, "
                    + "2026-12-08) que no recalculaba el header. No modifica ninguna linea, solo recalcula el "
                    + "encabezado desde lo que ya esta ahi.")
    public PedidoResponse recalcularTotales(@PathVariable Long id, @AuthenticationPrincipal JwtPrincipal principal) {
        return pedidoService.recalcularTotales(id, principal);
    }

    @PatchMapping("/{id}/planta")
    @Operation(summary = "Reasignar la planta que surte el pedido -- desde Previa de programación, ventas puede mover "
            + "un pedido de planta sin pedírselo a Dirección. Solo permitido mientras el pedido no tenga nada "
            + "entregado (antes de que salga la primera remision).")
    public PedidoResponse cambiarPlanta(@PathVariable Long id, @Valid @RequestBody CambiarPlantaPedidoRequest request,
                                         @AuthenticationPrincipal JwtPrincipal principal) {
        return pedidoService.cambiarPlanta(id, request, principal);
    }

    @PatchMapping("/{id}/obra")
    @Operation(summary = "Reasignar la obra de entrega del pedido. Solo permitido mientras el pedido no tenga nada "
            + "entregado (antes de que salga la primera remision).")
    public PedidoResponse cambiarObra(@PathVariable Long id, @Valid @RequestBody CambiarObraPedidoRequest request,
                                       @AuthenticationPrincipal JwtPrincipal principal) {
        return pedidoService.cambiarObra(id, request, principal);
    }

    @PatchMapping("/{id}/iva")
    @PreAuthorize("hasAuthority('pedidos.ajustar_iva')")
    @Operation(summary = "Agregar o quitar el IVA de un pedido ya creado (aplicarIva=true/false) -- corrección fiscal "
            + "que puede necesitarse ya autorizado el pedido; requiere permiso pedidos.ajustar_iva. 409 si ya tiene/"
            + "no tiene IVA segun el caso, o si el pedido esta cancelado/completo.")
    public PedidoResponse cambiarIva(@PathVariable Long id, @Valid @RequestBody CambiarIvaPedidoRequest request,
                                      @AuthenticationPrincipal JwtPrincipal principal,
                                      @RequestHeader(HttpHeaders.AUTHORIZATION) String authorization) {
        return pedidoService.cambiarIva(id, request, principal, authorization);
    }

    @PostMapping("/{id}/enviar-whatsapp-seguimiento")
    @Operation(summary = "Enviar el link de seguimiento del pedido al cliente por WhatsApp",
            description = "Usa la plantilla aprobada 'pedido_seguimiento' (con boton de rastreo) via la API de "
                    + "WhatsApp Business -- ya no abre un link wa.me manual. Reutiliza/genera el mismo token "
                    + "publico que 'Compartir seguimiento'. 409 si el cliente no tiene telefono o si Meta rechaza "
                    + "el envio (plantilla pendiente de aprobacion, numero no autorizado, etc).")
    public WhatsAppEnvioResponse enviarWhatsAppSeguimiento(@PathVariable Long id, @RequestHeader(HttpHeaders.AUTHORIZATION) String authorization) {
        return pedidoService.enviarWhatsAppSeguimiento(id, authorization);
    }

    @PostMapping("/{id}/enviar-whatsapp-seguimiento/destinatarios")
    @Operation(summary = "Igual que /enviar-whatsapp-seguimiento pero a varios destinatarios a la vez: el cliente "
            + "(incluirCliente) y/o contactos puntuales del cliente (contactoIds) -- 400 si no hay ningun "
            + "destinatario o un contactoId no pertenece a este cliente. Un destinatario individual sin telefono o "
            + "rechazado por Meta no aborta a los demas (ver 'resultados' en la respuesta).")
    public WhatsAppEnvioDestinatariosResponse enviarWhatsAppSeguimientoDestinatarios(@PathVariable Long id,
                                                                                      @RequestBody EnviarWhatsAppDestinatariosRequest request,
                                                                                      @AuthenticationPrincipal JwtPrincipal principal,
                                                                                      @RequestHeader(HttpHeaders.AUTHORIZATION) String authorization) {
        return pedidoService.enviarWhatsAppSeguimientoDestinatarios(id, request, authorization, principal);
    }

    @GetMapping("/{id}/bitacora")
    @Operation(summary = "Historial completo de acciones sobre el pedido (quien y cuando), en orden mas reciente primero")
    public List<BitacoraEventoResponse> bitacora(@PathVariable Long id) {
        return bitacoraService.listar("pedido", id);
    }
}
