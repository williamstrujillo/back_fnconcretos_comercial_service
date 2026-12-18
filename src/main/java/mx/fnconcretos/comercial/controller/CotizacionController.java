package mx.fnconcretos.comercial.controller;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import mx.fnconcretos.comercial.dto.request.ConvertirPedidoRequest;
import mx.fnconcretos.comercial.dto.request.CorregirMargenCotizacionRequest;
import mx.fnconcretos.comercial.dto.request.CotizacionRequest;
import mx.fnconcretos.comercial.dto.request.EnviarWhatsAppDestinatariosRequest;
import mx.fnconcretos.comercial.dto.request.EstatusRequest;
import mx.fnconcretos.comercial.dto.response.BitacoraEventoResponse;
import mx.fnconcretos.comercial.dto.response.CotizacionResponse;
import mx.fnconcretos.comercial.dto.response.EnUsoResponse;
import mx.fnconcretos.comercial.dto.response.PedidoResponse;
import mx.fnconcretos.comercial.dto.response.WhatsAppEnvioDestinatariosResponse;
import mx.fnconcretos.comercial.dto.response.WhatsAppEnvioResponse;
import mx.fnconcretos.comercial.security.JwtPrincipal;
import mx.fnconcretos.comercial.service.BitacoraService;
import mx.fnconcretos.comercial.service.CotizacionService;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDate;
import java.util.List;

@RestController
@RequestMapping("/cotizaciones")
@RequiredArgsConstructor
@SecurityRequirement(name = "bearerAuth")
@Tag(name = "cotizacion-controller", description = "Cotizaciones de concreto: negociacion, duplicado y conversion a pedido")
public class CotizacionController {

    private final CotizacionService cotizacionService;
    private final BitacoraService bitacoraService;

    @GetMapping
    @Operation(summary = "Buscar cotizaciones por cliente (id), estatus, folio (q, coincidencia parcial), "
            + "nombre de cliente (clienteNombre, coincidencia parcial, incluye cotizaciones sin cliente registrado) "
            + "o fecha de creacion (fecha, dia completo). Un Asesor Comercial solo ve las propias.")
    public List<CotizacionResponse> listar(@RequestParam(required = false) Long clienteId,
                                            @RequestParam(required = false) String estatus,
                                            @RequestParam(required = false) String q,
                                            @RequestParam(required = false) Long plantaId,
                                            @RequestParam(required = false) String clienteNombre,
                                            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate fecha,
                                            @AuthenticationPrincipal JwtPrincipal principal) {
        return cotizacionService.listar(clienteId, estatus, q, plantaId, clienteNombre, fecha, principal);
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "Generar cotizacion; un descuento mayor al limite por forma de pago requiere el permiso cotizaciones.aplicar_descuento_especial")
    public CotizacionResponse crear(@Valid @RequestBody CotizacionRequest request, @AuthenticationPrincipal JwtPrincipal principal,
                                     @RequestHeader(HttpHeaders.AUTHORIZATION) String authorization) {
        return cotizacionService.crear(request, principal, authorization);
    }

    @GetMapping("/{id}")
    @Operation(summary = "Obtener detalle de una cotizacion. Un Asesor Comercial solo puede ver la suya "
            + "propia (404 si no le pertenece).")
    public CotizacionResponse obtener(@PathVariable Long id, @AuthenticationPrincipal JwtPrincipal principal) {
        return cotizacionService.obtener(id, principal);
    }

    @PutMapping("/{id}")
    @Operation(summary = "Actualizar una cotizacion (solo mientras no este convertida a pedido)")
    public CotizacionResponse actualizar(@PathVariable Long id, @Valid @RequestBody CotizacionRequest request,
                                          @AuthenticationPrincipal JwtPrincipal principal,
                                          @RequestHeader(HttpHeaders.AUTHORIZATION) String authorization) {
        return cotizacionService.actualizar(id, request, principal, authorization);
    }

    @PatchMapping("/{id}/estatus")
    @Operation(summary = "Cambiar estatus de la cotizacion (negociacion, listo, cancelada)")
    public CotizacionResponse cambiarEstatus(@PathVariable Long id, @Valid @RequestBody EstatusRequest request,
                                              @AuthenticationPrincipal JwtPrincipal principal) {
        return cotizacionService.cambiarEstatus(id, request, principal);
    }

    @PatchMapping("/{id}/corregir-margen")
    @PreAuthorize("hasAuthority('cotizaciones.corregir_margen')")
    @Operation(summary = "Corregir el % de margen general de una cotizacion que se capturo mal -- a diferencia de "
            + "actualizar(), SI funciona ya convertida a pedido. Si ya existe un pedido generado, propaga el mismo "
            + "recalculo a sus lineas y totales (409 si el pedido ya tiene algo entregado). Requiere permiso "
            + "cotizaciones.corregir_margen.")
    public CotizacionResponse corregirMargen(@PathVariable Long id, @Valid @RequestBody CorregirMargenCotizacionRequest request,
                                              @AuthenticationPrincipal JwtPrincipal principal) {
        return cotizacionService.corregirMargen(id, request, principal);
    }

    @PostMapping("/{id}/duplicar")
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "Duplicar una cotizacion existente para negociar una nueva version (queda enlazada como cotizacionOrigen)")
    public CotizacionResponse duplicar(@PathVariable Long id, @AuthenticationPrincipal JwtPrincipal principal) {
        return cotizacionService.duplicar(id, principal);
    }

    @PostMapping("/{id}/convertir-pedido")
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "Convertir una cotizacion en estatus 'listo' en un pedido formal")
    public PedidoResponse convertirAPedido(@PathVariable Long id, @Valid @RequestBody ConvertirPedidoRequest request,
                                            @AuthenticationPrincipal JwtPrincipal principal,
                                            @RequestHeader(HttpHeaders.AUTHORIZATION) String authorization) {
        return cotizacionService.convertirAPedido(id, request, principal, authorization);
    }

    @PostMapping("/{id}/enviar-whatsapp")
    @Operation(summary = "Notificar al cliente por WhatsApp que su cotizacion esta lista (plantilla aprobada 'cotizacion_lista'), con boton al link publico de la cotizacion")
    public WhatsAppEnvioResponse enviarWhatsApp(@PathVariable Long id, @RequestHeader(HttpHeaders.AUTHORIZATION) String authorization) {
        return cotizacionService.enviarWhatsApp(id, authorization);
    }

    @PostMapping("/{id}/enviar-whatsapp/destinatarios")
    @Operation(summary = "Igual que /enviar-whatsapp pero a varios destinatarios a la vez: el cliente (incluirCliente) "
            + "y/o contactos puntuales del cliente (contactoIds) -- 400 si no hay ningun destinatario o un contactoId "
            + "no pertenece a este cliente. Un destinatario individual sin telefono o rechazado por Meta no aborta a "
            + "los demas (ver 'resultados' en la respuesta).")
    public WhatsAppEnvioDestinatariosResponse enviarWhatsAppDestinatarios(@PathVariable Long id,
                                                                           @RequestBody EnviarWhatsAppDestinatariosRequest request,
                                                                           @AuthenticationPrincipal JwtPrincipal principal,
                                                                           @RequestHeader(HttpHeaders.AUTHORIZATION) String authorization) {
        return cotizacionService.enviarWhatsAppDestinatarios(id, request, authorization, principal);
    }

    @GetMapping("/{id}/bitacora")
    @Operation(summary = "Historial completo de acciones sobre la cotizacion (quien y cuando), en orden mas reciente "
            + "primero. Un Asesor Comercial solo puede verla si la cotizacion es suya (404 si no).")
    public List<BitacoraEventoResponse> bitacora(@PathVariable Long id, @AuthenticationPrincipal JwtPrincipal principal) {
        cotizacionService.obtener(id, principal);
        return bitacoraService.listar("cotizacion", id);
    }

    @GetMapping("/usa-tipo-condicion/{tipoCondicionId}")
    @Operation(summary = "Si alguna cotizacion ya usa ese tipo de condicion (catalogo-service lo consulta antes de borrarlo)")
    public EnUsoResponse usaTipoCondicion(@PathVariable Long tipoCondicionId) {
        return EnUsoResponse.builder().enUso(cotizacionService.usaTipoCondicion(tipoCondicionId)).build();
    }
}
