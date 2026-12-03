-- Rol Ventas puede cancelar un pedido propio (PATCH /pedidos/{id}/cancelar, permiso
-- pedidos.cancelar) mientras no tenga ninguna remision generada -- ver PedidoService.cancelar.
-- Solo actualiza el COLUMN COMMENT documental (estatus_general sigue siendo varchar libre, no
-- ENUM, ver fnconcretos-comentarios-estatus-bd): agrega "cancelado" al catalogo de valores validos.
ALTER TABLE pedidos
  MODIFY COLUMN estatus_general VARCHAR(40) NOT NULL DEFAULT 'pendiente_autorizacion_pago'
  COMMENT 'valores validos: pendiente_autorizacion_pago, pendiente_autorizacion_logistica, autorizado, rechazado, programado, parcial, completo, cancelado';
