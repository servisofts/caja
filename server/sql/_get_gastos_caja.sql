-- Gastos registrados desde las cajas de una empresa en un rango de fechas (fecha de la caja).
-- Incluye los anulados (datos_anulacion no nulo) para que el reporte los muestre tachados.
-- Uso desde la app: MDL.caja.execute_function("_get_gastos_caja", [key_empresa, "2026-11-01", "2026-11-30"])
CREATE OR REPLACE FUNCTION public._get_gastos_caja(p_key_empresa character varying, p_fecha_ini character varying, p_fecha_fin character varying)
 RETURNS SETOF character varying
 LANGUAGE sql STABLE
AS $function$
    SELECT coalesce(json_agg(t ORDER BY t.fecha DESC, t.fecha_on DESC), '[]'::json)::varchar
    FROM (
        SELECT cd.key, cd.fecha, cd.fecha_on, cd.descripcion, cd.monto, cd.key_moneda, cd.tipo_cambio,
               cd.key_tipo_pago, cd.key_empresa_tipo_pago, etp.descripcion AS tipo_pago,
               cd.key_comprobante, cd.codigo_comprobante, cd.data, cd.datos_anulacion, cd.key_usuario,
               c.key AS key_caja, c.key_sucursal, c.key_punto_venta, c.key_usuario AS key_usuario_caja,
               (c.estado = 1 AND c.fecha_cierre IS NULL) AS caja_abierta
        FROM caja_detalle cd
        JOIN caja c ON c.key = cd.key_caja
        LEFT JOIN empresa_tipo_pago etp ON etp.key = cd.key_empresa_tipo_pago
        WHERE c.key_empresa = p_key_empresa
          AND cd.tipo = 'gasto'
          AND cd.estado > 0
          AND cd.fecha >= p_fecha_ini::date
          AND cd.fecha < p_fecha_fin::date + 1
    ) t
$function$;
