package Contabilidad;

import org.json.JSONArray;
import org.json.JSONObject;

import Component.Caja;
import Servisofts.SPGConect;
import Servisofts.SUtil;
import Servisofts.SocketCliente.SocketCliente;
import Util.ConectInstance;

/**
 * Ingreso de caja (caja_detalle tipo "ingreso"): dinero que entra al efectivo o a un banco sin una venta. Espejo del gasto
 * (Contabilidad.prepararGasto / gasto / anularGasto). Plan: developers/modulos/caja-ingreso-plan.md.
 *
 * Dos formas (data):
 * - Reembolso de un gasto: key_caja_detalle_original = el gasto. Va a la cuenta y al centro de costo del gasto; el gasto
 *   no puede tener factura ni retención (eso necesita nota de crédito); tope = gasto − reembolsos activos anteriores.
 * - Otro ingreso: key_cuenta_contable (y key_centro_costo opcional) elegidos.
 * Comprobante de ingreso: Debe cuenta del tipo de pago (debe_me en moneda extranjera) / Haber contrapartida.
 * Comisión de la pasarela: si el tipo de pago la tiene, data.cobra_comision es obligatorio (true/false) y con true se
 * registra igual que en las ventas (Comision.movimiento / asentar).
 */
public class Ingreso {

    private static String sql(String v) {
        return v == null ? "" : v.replace("'", "''");
    }

    private static double r2(double v) {
        return Math.round(v * 100.0) / 100.0;
    }

    private static boolean vacio(JSONObject o, String k) {
        return o == null || !o.has(k) || o.isNull(k) || o.optString(k, "").isEmpty() || "null".equals(o.optString(k));
    }

    private static JSONObject cuentaContable(String key) throws Exception {
        JSONObject r = SocketCliente.sendSinc("contabilidad", new JSONObject()
                .put("component", "cuenta_contable").put("type", "getByKey").put("key", key));
        return r == null ? null : r.optJSONObject("data");
    }

    /** Antes de insertar el movimiento: valida, completa data y deja __caja / __cuenta_tipo_pago para asentar(). */
    public static void preparar(JSONObject obj) throws Exception {
        JSONObject data = obj.getJSONObject("data");
        JSONObject caja = Caja.getByKey(data.optString("key_caja"));
        if (caja == null || caja.isEmpty())
            throw new Exception("No existe la caja.");
        if (caja.optInt("estado", 0) != 1 || !vacio(caja, "fecha_cierre"))
            throw new Exception("La caja esta cerrada.");
        String key_empresa = caja.getString("key_empresa");
        obj.put("key_empresa", key_empresa);
        double monto_me = r2(Math.abs(data.optDouble("monto", 0)));
        if (monto_me <= 0)
            throw new Exception("El monto del ingreso tiene que ser mayor a 0.");
        if (data.optString("descripcion", "").trim().isEmpty())
            throw new Exception("Escriba una descripcion del ingreso.");

        // Tipo de pago: habilitado en el punto de venta de la caja; efectivo o banco; con cuenta contable.
        String key_etp = data.optString("key_empresa_tipo_pago", "");
        JSONObject etp = SPGConect.ejecutarConsultaObject("select (select to_json(e.*) from empresa_tipo_pago e "
                + "join empresa_tipo_pago_punto_venta pv on pv.key_empresa_tipo_pago = e.key and pv.estado > 0 "
                + "where e.key = '" + sql(key_etp) + "' and e.estado > 0 and pv.key_punto_venta = '"
                + sql(caja.getString("key_punto_venta")) + "' limit 1) as json");
        if (etp == null || etp.isEmpty())
            throw new Exception("El tipo de pago no esta habilitado en este punto de venta.");
        String key_tipo_pago = etp.optString("key_tipo_pago");
        if (!"caja".equals(key_tipo_pago) && !"banco".equals(key_tipo_pago))
            throw new Exception("Un ingreso solo puede entrar a efectivo o a un banco.");
        String key_cuenta_tipo_pago = etp.optString("key_cuenta_contable", "");
        if (key_cuenta_tipo_pago.isEmpty())
            throw new Exception("El tipo de pago no tiene cuenta contable.");

        double tipo_cambio = 1;
        String key_moneda = etp.optString("key_moneda", "");
        if (!key_moneda.isEmpty()) {
            JSONObject moneda = Contabilidad.getMoneda(key_empresa, key_moneda);
            tipo_cambio = moneda == null ? 1 : moneda.optDouble("tipo_cambio", 1);
        } else {
            JSONObject base = Contabilidad.getMonedaBase(key_empresa);
            key_moneda = base == null ? "" : base.optString("key", "");
        }
        double monto = r2(monto_me * tipo_cambio);

        JSONObject extra = new JSONObject().put("monto_base", monto).put("key_cuenta_tipo_pago", key_cuenta_tipo_pago);
        String key_cuenta;
        String key_centro_costo = "";
        if (!vacio(data, "key_caja_detalle_original")) {
            // Reembolso de un gasto (de cualquier caja de la empresa, aunque esté cerrada o sea de otro mes).
            JSONObject gasto = SPGConect.ejecutarConsultaObject("select (select to_json(cd.*) from caja_detalle cd "
                    + "join caja c on c.key = cd.key_caja where cd.key = '" + sql(data.getString("key_caja_detalle_original"))
                    + "' and cd.tipo = 'gasto' and cd.estado > 0 and c.key_empresa = '" + sql(key_empresa) + "') as json");
            if (gasto == null || gasto.isEmpty())
                throw new Exception("No existe el gasto a reembolsar en esta empresa.");
            if (!vacio(gasto, "datos_anulacion") && !"{}".equals(gasto.optString("datos_anulacion")))
                throw new Exception("El gasto esta anulado: no se puede reembolsar.");
            JSONObject g = gasto.optJSONObject("data");
            if (g == null) g = new JSONObject();
            if (g.optBoolean("con_factura", false) || g.optJSONObject("retencion") != null)
                throw new Exception("El gasto tiene factura o retencion: su reembolso necesita una nota de credito. "
                        + "Registrelo como comprobante manual en contabilidad.");
            key_cuenta = g.optString("key_cuenta_contable", "");
            if (key_cuenta.isEmpty())
                throw new Exception("No se encuentra la cuenta del gasto.");
            key_centro_costo = g.optString("key_centro_costo", "");
            double gastoBase = g.has("monto_base") ? g.getDouble("monto_base")
                    : r2(Math.abs(gasto.getDouble("monto")) * gasto.optDouble("tipo_cambio", 1));
            JSONObject previos = SPGConect.ejecutarConsultaObject("select json_build_object('total', coalesce(sum(coalesce((cd.data->>'monto_base')::numeric, "
                    + "round((cd.monto * coalesce(nullif(cd.tipo_cambio, 0), 1))::numeric, 2))), 0)) as json from caja_detalle cd "
                    + "where cd.tipo = 'ingreso' and cd.estado > 0 and cd.key_caja_detalle_original = '" + sql(gasto.getString("key"))
                    + "' and (cd.datos_anulacion is null or cd.datos_anulacion::text in ('null', '{}'))");
            double reembolsado = previos == null ? 0 : previos.optDouble("total", 0);
            double disponible = r2(gastoBase - reembolsado);
            if (monto > disponible + 0.001)
                throw new Exception("El reembolso (" + monto + " en moneda base) supera lo que queda por reembolsar del gasto ("
                        + disponible + " de " + r2(gastoBase) + ").");
            extra.put("reembolso_de", gasto.optString("codigo_comprobante", gasto.getString("key")))
                    .put("gasto_monto_base", r2(gastoBase)).put("reembolsado_antes", r2(reembolsado));
            data.put("key_caja_detalle_original", gasto.getString("key"));
        } else {
            key_cuenta = data.optString("key_cuenta_contable", "");
            if (key_cuenta.isEmpty())
                throw new Exception("Indique el gasto que se reembolsa o la cuenta contable del ingreso.");
            key_centro_costo = vacio(data, "key_centro_costo") ? "" : data.getString("key_centro_costo");
            data.remove("key_caja_detalle_original");
        }
        if (key_cuenta.equals(key_cuenta_tipo_pago))
            throw new Exception("La cuenta del ingreso no puede ser la misma del tipo de pago.");
        JSONObject cuenta = cuentaContable(key_cuenta);
        if (cuenta == null || !key_empresa.equals(cuenta.optString("key_empresa")) || cuenta.optInt("estado", 0) <= 0)
            throw new Exception("La cuenta del ingreso no es una cuenta activa de la empresa.");

        // Comisión de la pasarela: hay que decirlo explícitamente cuando el tipo de pago la cobra.
        boolean tieneComision = Comision.porcentaje(etp) > 0;
        if (tieneComision && !data.has("cobra_comision"))
            throw new Exception("El tipo de pago cobra comision (" + etp.optDouble("comision_porcentaje") + "%): indique si la pasarela "
                    + "cobrara comision por este ingreso (cobra_comision true o false).");
        boolean cobraComision = tieneComision && data.optBoolean("cobra_comision", false);

        extra.put("key_cuenta_contable", key_cuenta)
                .put("cuenta", cuenta.optString("codigo") + " " + cuenta.optString("descripcion"))
                .put("cobra_comision", cobraComision);
        if (!key_centro_costo.isEmpty())
            extra.put("key_centro_costo", key_centro_costo);

        data.put("monto", monto_me);
        data.put("tipo_cambio", tipo_cambio);
        data.put("key_moneda", key_moneda);
        data.put("key_tipo_pago", key_tipo_pago);
        data.put("key_empresa_tipo_pago", key_etp);
        if (vacio(data, "fecha"))
            data.put("fecha", caja.getString("fecha"));
        data.put("data", extra);
        data.remove("key_cuenta_contable");
        data.remove("key_centro_costo");
        data.remove("cobra_comision");
        data.put("__cuenta_tipo_pago", key_cuenta_tipo_pago);
        data.put("__caja", caja);
        obj.put("__etp", etp);
    }

    /** Después de insertar el movimiento: comprobante de ingreso y, si corresponde, la comisión. */
    public static void asentar(JSONObject obj, ConectInstance conectInstance) throws Exception {
        JSONObject data = obj.getJSONObject("data");
        JSONObject caja = data.getJSONObject("__caja");
        JSONObject etp = (JSONObject) obj.remove("__etp");
        String key_empresa = obj.getString("key_empresa");
        JSONObject extra = data.getJSONObject("data");
        double monto_me = data.getDouble("monto");
        double monto = extra.getDouble("monto_base");
        String glosa = data.getString("descripcion");
        boolean reembolso = extra.has("reembolso_de");

        JSONObject tags = new JSONObject()
                .put("key_usuario", obj.optString("key_usuario"))
                .put("key_punto_venta", caja.optString("key_punto_venta"))
                .put("key_caja", caja.optString("key"))
                .put("key_sucursal", caja.optString("key_sucursal"))
                .put("key_caja_detalle", data.getString("key"))
                .put("linea", "ingreso");
        if (reembolso)
            tags.put("key_caja_detalle_original", data.getString("key_caja_detalle_original"));
        JSONObject tagsContra = extra.optString("key_centro_costo", "").isEmpty() ? tags
                : new JSONObject(tags.toString()).put("key_centro_costo", extra.getString("key_centro_costo"));

        JSONArray detalle = new JSONArray();
        JSONObject lineaPago = new JSONObject().put("key_cuenta_contable", data.getString("__cuenta_tipo_pago"))
                .put("glosa", glosa).put("debe", monto).put("tags", tags);
        if (data.optDouble("tipo_cambio", 1) != 1)
            lineaPago.put("debe_me", r2(monto_me));
        detalle.put(lineaPago);
        detalle.put(new JSONObject().put("key_cuenta_contable", extra.getString("key_cuenta_contable"))
                .put("glosa", glosa).put("haber", monto).put("tags", tagsContra));

        String descripcion = reembolso ? "Reembolso de gasto " + extra.getString("reembolso_de") + ": " + glosa
                : "Ingreso de caja: " + glosa;
        JSONObject resp = SocketCliente.sendSinc("contabilidad", new JSONObject()
                .put("component", "asiento_contable").put("type", "set")
                .put("key_usuario", obj.optString("key_usuario")).put("key_empresa", key_empresa)
                .put("data", new JSONObject().put("tipo", "ingreso").put("fecha", data.getString("fecha").substring(0, 10))
                        .put("descripcion", descripcion).put("observacion", glosa).put("detalle", detalle)));
        if (resp == null || !"exito".equals(resp.optString("estado")) || resp.optJSONObject("data") == null)
            throw new Exception(resp == null ? "Contabilidad no respondio." : resp.optString("error", "Error al generar el asiento del ingreso."));
        JSONObject asiento = resp.getJSONObject("data");
        conectInstance.editObject("caja_detalle", new JSONObject()
                .put("key", data.getString("key"))
                .put("key_comprobante", asiento.getString("key"))
                .put("codigo_comprobante", asiento.getString("codigo")));
        data.put("key_comprobante", asiento.getString("key"));
        data.put("codigo_comprobante", asiento.getString("codigo"));

        if (extra.optBoolean("cobra_comision", false) && etp != null) {
            JSONObject det = new JSONObject(data.toString());
            det.remove("__caja");
            det.remove("__cuenta_tipo_pago");
            JSONObject c = Comision.movimiento(etp, det, monto);
            if (c != null) {
                c.remove("key_caja_detalle_original");
                JSONArray comisiones = new JSONArray().put(c);
                Comision.asentar(comisiones, caja, key_empresa, obj.optString("key_usuario"), false);
                conectInstance.insertArray("caja_detalle", comisiones);
                data.put("comision", new JSONObject().put("monto", c.getDouble("monto"))
                        .put("codigo_comprobante", c.optString("codigo_comprobante")));
            }
        }
        data.remove("__caja");
        data.remove("__cuenta_tipo_pago");
    }

    /** caja_detalle/anularIngreso { key_caja_detalle, motivo }: inverso del ingreso (y de su comisión), con la caja abierta. */
    public static void anular(JSONObject obj, ConectInstance conectInstance) throws Exception {
        String key_ingreso = obj.optString("key_caja_detalle", "");
        String motivo = obj.optString("motivo", "").trim();
        if (motivo.isEmpty())
            throw new Exception("Escriba el motivo de la anulacion.");
        JSONObject ing = SPGConect.ejecutarConsultaObject("select (select to_json(cd.*) from caja_detalle cd where cd.key = '"
                + sql(key_ingreso) + "' and cd.tipo = 'ingreso' and cd.estado > 0) as json");
        if (ing == null || ing.isEmpty())
            throw new Exception("No existe el ingreso.");
        if (!vacio(ing, "datos_anulacion") && !"{}".equals(ing.optString("datos_anulacion")))
            throw new Exception("El ingreso ya fue anulado.");
        JSONObject extra = ing.optJSONObject("data");
        if (extra == null || extra.optString("key_cuenta_contable", "").isEmpty() || extra.optString("key_cuenta_tipo_pago", "").isEmpty())
            throw new Exception("Este ingreso no se registro con el formato actual: corrijalo con un comprobante manual.");
        JSONObject caja = Caja.getByKey(ing.getString("key_caja"));
        if (caja == null || caja.optInt("estado", 0) != 1 || !vacio(caja, "fecha_cierre"))
            throw new Exception("Solo se puede anular un ingreso mientras su caja esta abierta.");
        String key_empresa = caja.getString("key_empresa");
        double monto_me = Math.abs(ing.getDouble("monto"));
        double monto = extra.getDouble("monto_base");

        if ("caja".equals(ing.optString("key_tipo_pago"))) {
            double saldo = 0;
            JSONArray saldos = Caja.getMontoCajaTipoPago(caja.getString("key"));
            for (int i = 0; saldos != null && i < saldos.length(); i++) {
                JSONObject item = saldos.getJSONObject(i);
                if (ing.optString("key_empresa_tipo_pago").equals(item.optString("key_empresa_tipo_pago")))
                    saldo += item.optDouble("monto", 0);
            }
            if (r2(saldo) < r2(monto_me))
                throw new Exception("No hay suficiente efectivo en caja para anular este ingreso (disponible " + r2(saldo) + ").");
        }

        String fecha = caja.getString("fecha");
        String glosa = "Anulacion: " + ing.optString("descripcion") + " (" + motivo + ")";
        JSONObject tags = new JSONObject().put("key_usuario", obj.optString("key_usuario"))
                .put("key_punto_venta", caja.optString("key_punto_venta")).put("key_caja", caja.optString("key"))
                .put("key_sucursal", caja.optString("key_sucursal")).put("key_caja_detalle", ing.getString("key"))
                .put("linea", "ingreso");
        JSONObject tagsContra = extra.optString("key_centro_costo", "").isEmpty() ? tags
                : new JSONObject(tags.toString()).put("key_centro_costo", extra.getString("key_centro_costo"));
        JSONArray detalle = new JSONArray();
        detalle.put(new JSONObject().put("key_cuenta_contable", extra.getString("key_cuenta_contable"))
                .put("glosa", glosa).put("debe", monto).put("tags", tagsContra));
        JSONObject lineaPago = new JSONObject().put("key_cuenta_contable", extra.getString("key_cuenta_tipo_pago"))
                .put("glosa", glosa).put("haber", monto).put("tags", tags);
        if (ing.optDouble("tipo_cambio", 1) != 1)
            lineaPago.put("haber_me", r2(monto_me));
        detalle.put(lineaPago);
        JSONObject resp = SocketCliente.sendSinc("contabilidad", new JSONObject()
                .put("component", "asiento_contable").put("type", "set")
                .put("key_usuario", obj.optString("key_usuario")).put("key_empresa", key_empresa)
                .put("data", new JSONObject().put("tipo", "egreso").put("fecha", fecha.substring(0, 10))
                        .put("descripcion", "Anulacion de ingreso de caja: " + ing.optString("descripcion"))
                        .put("observacion", glosa).put("detalle", detalle)));
        if (resp == null || !"exito".equals(resp.optString("estado")) || resp.optJSONObject("data") == null)
            throw new Exception(resp == null ? "Contabilidad no respondio." : resp.optString("error", "Error al generar el asiento de anulacion."));
        JSONObject asiento = resp.getJSONObject("data");

        String key_anulacion = SUtil.uuid();
        conectInstance.insertArray("caja_detalle", new JSONArray().put(new JSONObject()
                .put("key", key_anulacion).put("estado", 1).put("fecha_on", SUtil.now()).put("fecha", fecha)
                .put("key_usuario", obj.optString("key_usuario")).put("key_caja", caja.getString("key"))
                .put("tipo", "anulacion_ingreso").put("descripcion", "Anulacion de ingreso: " + ing.optString("descripcion"))
                .put("monto", -monto_me).put("key_moneda", ing.opt("key_moneda")).put("tipo_cambio", ing.optDouble("tipo_cambio", 1))
                .put("key_tipo_pago", ing.opt("key_tipo_pago")).put("key_empresa_tipo_pago", ing.opt("key_empresa_tipo_pago"))
                .put("key_caja_detalle_original", ing.getString("key"))
                .put("key_comprobante", asiento.getString("key")).put("codigo_comprobante", asiento.getString("codigo"))));

        // Comisión del ingreso: se revierte como en anularAmortizacion.
        JSONArray comisiones = Comision.deCobro(ing.getString("key"));
        String codigoComision = null;
        if (comisiones.length() > 0) {
            JSONArray reversiones = new JSONArray();
            for (int i = 0; i < comisiones.length(); i++) {
                JSONObject c = comisiones.getJSONObject(i);
                reversiones.put(new JSONObject(c.toString())
                        .put("key", SUtil.uuid()).put("key_caja", caja.getString("key"))
                        .put("monto", c.getDouble("monto") * -1)
                        .put("descripcion", "ANULACION: " + c.optString("descripcion"))
                        .put("tipo", "reversion_comision").put("fecha_on", SUtil.now()).put("fecha", fecha)
                        .put("estado", 1).put("key_usuario", obj.optString("key_usuario")));
            }
            Comision.asentar(reversiones, caja, key_empresa, obj.optString("key_usuario"), true);
            conectInstance.insertArray("caja_detalle", reversiones);
            codigoComision = reversiones.getJSONObject(0).optString("codigo_comprobante");
        }

        conectInstance.editObject("caja_detalle", new JSONObject().put("key", ing.getString("key"))
                .put("datos_anulacion", new JSONObject().put("motivo", motivo).put("key_usuario", obj.optString("key_usuario"))
                        .put("fecha", SUtil.now()).put("key_caja_detalle_anulacion", key_anulacion)
                        .put("codigo_comprobante", asiento.getString("codigo"))));
        JSONObject res = new JSONObject().put("key_caja_detalle_anulacion", key_anulacion)
                .put("codigo_comprobante", asiento.getString("codigo"));
        if (codigoComision != null)
            res.put("codigo_comprobante_comision", codigoComision);
        obj.put("data", res);
    }
}
