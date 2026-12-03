-- Base: servisofts.caja (192.168.5.45)
-- Reporte de gastos (Pages/caja/reporteGastos.js, MCP): agrega lo reembolsado de cada gasto con ingresos de caja
-- (caja_detalle tipo "ingreso" con key_caja_detalle_original = el gasto, activos y sin anular) y el neto.
-- reembolsado y neto en moneda base (data.monto_base del ingreso; el del gasto es su data.monto_base o |monto| × tc).
-- Columnas nuevas al final; las existentes no cambian. Plan: developers/modulos/caja-ingreso-plan.md
--
-- Rollback: la versión anterior está en sql/_get_gastos_caja.sql.
CREATE OR REPLACE FUNCTION public._get_gastos_caja(p_key_empresa character varying, p_fecha_ini character varying, p_fecha_fin character varying)
 RETURNS SETOF character varying
 LANGUAGE sql
 STABLE
AS $function$
    SELECT coalesce(json_agg(t ORDER BY t.fecha DESC, t.fecha_on DESC), '[]'::json)::varchar
    FROM (
        SELECT cd.key, cd.fecha, cd.fecha_on, cd.descripcion, cd.monto, cd.key_moneda, cd.tipo_cambio,
               cd.key_tipo_pago, cd.key_empresa_tipo_pago, etp.descripcion AS tipo_pago,
               cd.key_comprobante, cd.codigo_comprobante, cd.data, cd.datos_anulacion, cd.key_usuario,
               c.key AS key_caja, c.key_sucursal, c.key_punto_venta, c.key_usuario AS key_usuario_caja,
               (c.estado = 1 AND c.fecha_cierre IS NULL) AS caja_abierta,
               coalesce(r.reembolsado, 0) AS reembolsado,
               round(coalesce((cd.data->>'monto_base')::numeric, abs(cd.monto * coalesce(nullif(cd.tipo_cambio, 0), 1))::numeric)
                     - coalesce(r.reembolsado, 0), 2) AS neto,
               coalesce(r.reembolsos, '[]'::json) AS reembolsos
        FROM caja_detalle cd
        JOIN caja c ON c.key = cd.key_caja
        LEFT JOIN empresa_tipo_pago etp ON etp.key = cd.key_empresa_tipo_pago
        LEFT JOIN LATERAL (
            SELECT round(sum((i.data->>'monto_base')::numeric), 2) AS reembolsado,
                   json_agg(json_build_object('key', i.key, 'fecha', i.fecha, 'monto', i.monto,
                            'monto_base', (i.data->>'monto_base')::numeric, 'codigo_comprobante', i.codigo_comprobante)
                            ORDER BY i.fecha) AS reembolsos
            FROM caja_detalle i
            WHERE i.key_caja_detalle_original = cd.key AND i.tipo = 'ingreso' AND i.estado > 0
              AND (i.datos_anulacion IS NULL OR i.datos_anulacion::text IN ('null', '{}'))
        ) r ON true
        WHERE c.key_empresa = p_key_empresa
          AND cd.tipo = 'gasto'
          AND cd.estado > 0
          AND cd.fecha >= p_fecha_ini::date
          AND cd.fecha < p_fecha_fin::date + 1
    ) t
$function$;
