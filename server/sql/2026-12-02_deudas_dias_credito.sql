-- Deudas (modulos/deudas-plan.md, base servisofts.caja): días de crédito del tipo de pago crédito. Una venta o compra a
-- crédito sin plan de pagos crea una cuota que vence a hoy + dias_credito (compra_venta CompraVentaCaja). Vacío o 0 = hoy,
-- como hasta ahora. El carrito lo usa para proponer la fecha de la primera cuota.
alter table empresa_tipo_pago add column if not exists dias_credito integer;
