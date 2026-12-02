package Contabilidad;

import org.json.JSONArray;
import org.json.JSONObject;

import Servisofts.SPGConect;
import Servisofts.SUtil;
import Servisofts.SocketCliente.SocketCliente;

/**
 * Comisión del tipo de pago (empresa_tipo_pago.comision_porcentaje / key_cuenta_comision): la pasarela o el banco
 * descuenta un % de lo cobrado (tarjeta). Por cada cobro (venta o cuota) con ese tipo de pago se registra un movimiento
 * "comision" negativo en la caja y un comprobante Debe gasto de comisión / Haber cuenta del tipo de pago, con
 * tags.linea = "comision": la anulación de la venta en contabilidad invierte esas líneas (AsientoImpuestos) y la de caja
 * invierte el movimiento (va con el mismo key_compra_venta). Sin porcentaje o sin cuenta no hace nada.
 */
public class Comision {

    public static double porcentaje(JSONObject etp) {
        if (etp == null || etp.optString("key_cuenta_comision", "").isEmpty()) return 0;
        double p = etp.optDouble("comision_porcentaje", 0);
        return Double.isNaN(p) || p <= 0 ? 0 : p;
    }

    /**
     * Movimiento de comisión del cobro det (movimiento de caja ya armado, monto en la moneda del tipo de pago) o null si el
     * tipo de pago no cobra comisión. montoBase = el cobro en moneda base.
     */
    public static JSONObject movimiento(JSONObject etp, JSONObject det, double montoBase) {
        double pct = porcentaje(etp);
        if (pct <= 0) return null;
        double comision = redondear(Math.abs(det.getDouble("monto")) * pct / 100.0);
        double comisionBase = redondear(Math.abs(montoBase) * pct / 100.0);
        if (comisionBase <= 0) return null;
        JSONObject origen = det.optJSONObject("data");
        JSONObject data = new JSONObject()
                .put("comision", true)
                .put("porcentaje", pct)
                .put("monto_base", comisionBase)
                .put("key_cuenta_comision", etp.getString("key_cuenta_comision"))
                .put("key_cuenta_tipo_pago", etp.getString("key_cuenta_contable"))
                .put("key_caja_detalle_origen", det.getString("key"));
        if (origen != null && !origen.optString("pago_tarjeta", "").isEmpty()) data.put("pago_tarjeta", origen.getString("pago_tarjeta"));
        JSONObject m = new JSONObject(det.toString());
        m.remove("key_comprobante");
        m.remove("codigo_comprobante");
        m.remove("tipo_pago");
        return m.put("key", SUtil.uuid())
                .put("tipo", "comision")
                .put("monto", -comision)
                .put("descripcion", "Comisión " + fmt(pct) + "% " + etp.optString("descripcion"))
                .put("data", data);
    }

    /**
     * Comprobante de los movimientos de comisión de una misma operación (reversion = true para anularlos). Pone
     * key_comprobante / codigo_comprobante en cada movimiento.
     */
    public static JSONObject asentar(JSONArray movimientos, JSONObject caja, String key_empresa, String key_usuario, boolean reversion)
            throws Exception {
        JSONArray detalle = new JSONArray();
        String fecha = null;
        for (int i = 0; i < movimientos.length(); i++) {
            JSONObject m = movimientos.getJSONObject(i);
            JSONObject d = m.getJSONObject("data");
            if (fecha == null) fecha = m.optString("fecha", SUtil.now()).substring(0, 10);
            JSONObject tags = new JSONObject()
                    .put("key_usuario", key_usuario)
                    .put("key_caja", caja.optString("key"))
                    .put("key_punto_venta", caja.optString("key_punto_venta"))
                    .put("key_sucursal", caja.optString("key_sucursal"))
                    .put("key_empresa_tipo_pago", m.optString("key_empresa_tipo_pago"))
                    .put("key_caja_detalle", m.getString("key"))
                    .put("linea", "comision");
            if (!m.optString("key_compra_venta", "").isEmpty()) tags.put("key_compra_venta", m.getString("key_compra_venta"));
            String glosa = (reversion ? "Anulación: " : "") + m.optString("descripcion");
            double monto = d.getDouble("monto_base");
            detalle.put(new JSONObject().put("key_cuenta_contable", d.getString("key_cuenta_comision")).put("glosa", glosa)
                    .put(reversion ? "haber" : "debe", monto).put("tags", tags));
            detalle.put(new JSONObject().put("key_cuenta_contable", d.getString("key_cuenta_tipo_pago")).put("glosa", glosa)
                    .put(reversion ? "debe" : "haber", monto).put("tags", tags));
        }
        String descripcion = reversion ? "Anulación de comisión de cobro" : "Comisión de cobro";
        JSONObject resp = SocketCliente.sendSinc("contabilidad", new JSONObject()
                .put("component", "asiento_contable").put("type", "set")
                .put("key_usuario", key_usuario).put("key_empresa", key_empresa)
                .put("data", new JSONObject().put("tipo", "traspaso").put("fecha", fecha)
                        .put("descripcion", descripcion).put("observacion", descripcion).put("detalle", detalle)));
        if (resp == null || !"exito".equals(resp.optString("estado")) || resp.optJSONObject("data") == null)
            throw new Exception(resp == null ? "Contabilidad no respondio." : resp.optString("error", "Error al generar el asiento de la comisión."));
        JSONObject asiento = resp.getJSONObject("data");
        for (int i = 0; i < movimientos.length(); i++)
            movimientos.getJSONObject(i).put("key_comprobante", asiento.getString("key")).put("codigo_comprobante", asiento.optString("codigo"));
        return asiento;
    }

    /** Movimientos de comisión activos de un cobro (para anular una amortización). */
    public static JSONArray deCobro(String key_caja_detalle) throws Exception {
        JSONArray arr = SPGConect.ejecutarConsultaArray("select coalesce(json_agg(cd.*), '[]'::json) as json from caja_detalle cd "
                + "where cd.tipo = 'comision' and cd.estado > 0 and cd.data->>'key_caja_detalle_origen' = '"
                + key_caja_detalle.replace("'", "") + "'");
        return arr == null ? new JSONArray() : arr;
    }

    private static double redondear(double v) {
        return Math.round(v * 100.0) / 100.0;
    }

    private static String fmt(double v) {
        return v == Math.rint(v) ? String.valueOf((long) v) : String.valueOf(v);
    }
}
