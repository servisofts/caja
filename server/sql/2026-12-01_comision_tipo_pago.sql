-- Comisión del tipo de pago (base servisofts.caja): la pasarela o el banco descuenta un % de cada cobro (tarjeta).
-- Con porcentaje > 0 y cuenta, cada venta o cuota cobrada con ese tipo de pago registra un movimiento "comision" y su
-- comprobante (caja Contabilidad/Comision.java). Vacías = sin comisión.
alter table empresa_tipo_pago add column if not exists comision_porcentaje numeric(6,3);
alter table empresa_tipo_pago add column if not exists key_cuenta_comision varchar;
