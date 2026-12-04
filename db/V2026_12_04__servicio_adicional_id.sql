-- Pedido del usuario (2026-12-04): nuevo tipo de linea "servicio_adicional" (flete, mano de obra,
-- etc. -- catalogo-service/servicios_adicionales), mismo criterio que servicio_bombeo_id (solo el
-- id, catalogo-service vive en otro servicio, sin FK real entre bases).
ALTER TABLE `cotizacion_detalle`
  ADD COLUMN `servicio_adicional_id` BIGINT UNSIGNED DEFAULT NULL AFTER `servicio_bombeo_id`;

ALTER TABLE `pedido_detalle`
  ADD COLUMN `servicio_adicional_id` BIGINT UNSIGNED DEFAULT NULL AFTER `servicio_bombeo_id`;
