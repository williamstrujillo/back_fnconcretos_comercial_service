-- Si el asesor capturo el precio unitario a mano (linea ya generada, editada despues), ese precio
-- YA es el final -- no se le vuelve a sumar el recargo foraneo encima al guardar (ver
-- CotizacionService.calcularLineas). Antes se recalculaba el recargo sobre CUALQUIER valor de
-- precioUnitarioBase cada vez que se guardaba, aunque ya fuera el precio final capturado a mano.
ALTER TABLE cotizacion_detalle
  ADD COLUMN precio_fijo TINYINT(1) NOT NULL DEFAULT 0 AFTER porcentaje_descuento_linea;
