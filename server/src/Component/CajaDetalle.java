package Component;

import org.json.JSONArray;
import org.json.JSONObject;

import Contabilidad.Comision;
import Contabilidad.Contabilidad;
import Contabilidad.Ingreso;
import Servisofts.SPG;
import Servisofts.SPGConect;
import Servisofts.SUtil;
import Servisofts.SocketCliente.SocketCliente;
import Util.ConectInstance;
import Servisofts.Server.SSSAbstract.SSSessionAbstract;

public class CajaDetalle {
    public static final String COMPONENT = "caja_detalle";

    public static void onMessage(JSONObject obj, SSSessionAbstract session) {
        switch (obj.getString("type")) {
            case "getAll":
                getAll(obj, session);
                break;
            case "getByKey":
                getByKey(obj, session);
                break;
            case "registro":
                registro(obj, session);
                break;
            case "editar":
                editar(obj, session);
                break;
            case "compra":
                compra(obj, session);
                break;
            case "venta":
                venta(obj, session);
                break;
            case "traspaso":
                traspaso(obj, session);
                break;
            case "amortizarCuotaCompra": // amortiza compra y venta
                amortizarCuotaCompra(obj, session);
                break;

            case "anularVenta":
                anular(obj, session, "venta");
                break;
            case "anularCompra":
                anular(obj, session, "compra");
                break;
            case "anularAmortizacion":
                anularAmortizacion(obj, session);
                break;
            case "anularGasto":
                anularGasto(obj, session);
                break;
            case "anularIngreso":
                anularIngreso(obj, session);
                break;
            case "comisionesPagos":
                comisionesPagos(obj);
                break;
        }
    }

    /**
     * Comisión ya registrada al cobrar (Contabilidad.Comision) de pagos con tarjeta, para la liquidación de Linkser (serp):
     * {key_empresa, cobros:[key pago], reembolsos:[key pago]} -> {cobros, reembolsos} en moneda base. cobros = comisiones
     * registradas; reembolsos = comisiones revertidas al anular esos pagos.
     */
    public static void comisionesPagos(JSONObject obj) {
        try {
            String empresa = obj.getString("key_empresa").replace("'", "");
            String cobros = lista(obj.optJSONArray("cobros")), reembolsos = lista(obj.optJSONArray("reembolsos"));
            JSONObject r = SPGConect.ejecutarConsultaObject("select json_build_object("
                    + "'cobros', coalesce(sum((cd.data->>'monto_base')::numeric) filter (where cd.tipo = 'comision' and cd.data->>'pago_tarjeta' = any(array[" + cobros + "]::text[])), 0), "
                    + "'reembolsos', coalesce(sum((cd.data->>'monto_base')::numeric) filter (where cd.tipo <> 'comision' and cd.data->>'pago_tarjeta' = any(array[" + reembolsos + "]::text[])), 0)"
                    + ") as json from caja_detalle cd join caja c on c.key = cd.key_caja "
                    + "where c.key_empresa = '" + empresa + "' and cd.estado > 0 and cd.data->>'comision' = 'true'");
            obj.put("data", r);
            obj.put("estado", "exito");
        } catch (Exception e) {
            e.printStackTrace();
            obj.put("estado", "error");
            obj.put("error", e.getMessage());
        }
    }

    private static String lista(JSONArray keys) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; keys != null && i < keys.length(); i++) {
            if (sb.length() > 0) sb.append(",");
            sb.append("'").append(keys.optString(i).replace("'", "")).append("'");
        }
        return sb.toString();
    }

    // Anula un gasto: devuelve el dinero al mismo tipo de pago (movimiento "anulacion_gasto"), genera el
    // asiento inverso y marca el gasto con datos_anulacion. Solo con la caja del gasto abierta.
    public static void anularGasto(JSONObject obj, SSSessionAbstract session) {
        ConectInstance conectInstance = null;
        try {
            conectInstance = new ConectInstance();
            conectInstance.Transacction();
            Contabilidad.anularGasto(obj, conectInstance);
            conectInstance.commit();
            obj.put("estado", "exito");
        } catch (Exception e) {
            if (conectInstance != null) conectInstance.rollback();
            obj.put("estado", "error");
            obj.put("error", e.getMessage());
            e.printStackTrace();
        } finally {
            if (conectInstance != null) conectInstance.close();
        }
    }

    /** Anula un ingreso de caja (Contabilidad.Ingreso). */
    public static void anularIngreso(JSONObject obj, SSSessionAbstract session) {
        ConectInstance conectInstance = null;
        try {
            conectInstance = new ConectInstance();
            conectInstance.Transacction();
            Ingreso.anular(obj, conectInstance);
            conectInstance.commit();
            obj.put("estado", "exito");
        } catch (Exception e) {
            if (conectInstance != null) conectInstance.rollback();
            obj.put("estado", "error");
            obj.put("error", e.getMessage());
            e.printStackTrace();
        } finally {
            if (conectInstance != null) conectInstance.close();
        }
    }

    public static void anularAmortizacion(JSONObject obj, SSSessionAbstract session) {
        ConectInstance conectInstance = null;

        try {
            conectInstance = new ConectInstance();
            conectInstance.Transacction();

            // Pago de cuota con tarjeta (Cybersource): se devuelve el dinero ANTES de anular, como en anular venta.
            // Si la devolución falla, no se anula nada.
            JSONObject pedido = obj.optJSONObject("data");
            String keyDetallePedido = pedido == null ? "" : pedido.optString("key_caja_detalle", "");
            if (!keyDetallePedido.isEmpty()) {
                JSONObject previo = CajaDetalle.getByKey(keyDetallePedido);
                JSONObject datosPrevio = previo == null ? null : previo.optJSONObject("data");
                if (datosPrevio != null && !datosPrevio.optString("pago_tarjeta", "").isEmpty()) {
                    cybersource(new JSONObject().put("component", "link_pago").put("type", "reembolsar")
                            .put("key", datosPrevio.getString("pago_tarjeta")).put("key_empresa", obj.getString("key_empresa"))
                            .put("referencia", keyDetallePedido));
                }
            }

            JSONObject empresaTipoPago = EmpresaTipoPago.getAll(obj.getString("key_empresa"));
            obj.put("component", "compra_venta");
            obj.put("empresa_tipo_pago", empresaTipoPago);

            JSONObject respuesta = SocketCliente.sendSinc("compra_venta", obj);

            if (respuesta.getString("estado").equals("error")) {
                throw new Exception(respuesta.optString("error", "Error al anular la amortización en compra venta"));
            }

            JSONObject data = respuesta.getJSONObject("data");
            String key_caja_detalle = data.getString("key_caja_detalle");

            JSONObject original = CajaDetalle.getByKey(key_caja_detalle);
            if (original == null || original.isEmpty()) {
                throw new Exception("No se encontró el movimiento de caja original de esta amortización");
            }

            String key_caja_original = original.getString("key_caja");
            JSONObject cajaOriginal = Caja.getByKey(key_caja_original);
            String key_punto_venta = cajaOriginal.optString("key_punto_venta");

            // La reversión se registra en la caja actualmente ABIERTA de ese punto de
            // venta,
            // no necesariamente en la misma caja (ya cerrada) donde se hizo la
            // amortización.
            JSONObject cajasPuntoVenta = Caja.getByKeyPuntoVenta(key_punto_venta);
            JSONObject cajaDestino = null;
            if (cajasPuntoVenta != null && !cajasPuntoVenta.isEmpty()) {
                for (String k : JSONObject.getNames(cajasPuntoVenta)) {
                    JSONObject c = cajasPuntoVenta.getJSONObject(k);
                    if (c.optInt("estado", 0) == 1) {
                        cajaDestino = c;
                        break;
                    }
                }
            }
            if (cajaDestino == null) {
                throw new Exception("No hay una caja abierta para el punto de venta de la amortización original");
            }

            JSONObject reversion = new JSONObject(original.toString());
            reversion.put("key", SUtil.uuid());
            reversion.put("key_caja", cajaDestino.getString("key"));
            reversion.put("monto", original.getDouble("monto") * -1);
            reversion.put("descripcion", "ANULACION: " + original.optString("descripcion"));
            reversion.put("tipo", "reversion_amortizacion");
            reversion.put("fecha_on", SUtil.now());
            reversion.put("fecha", SUtil.now());
            reversion.put("estado", 1);
            reversion.put("key_usuario", obj.getString("key_usuario"));

            conectInstance.insertArray(COMPONENT, new JSONArray().put(reversion));

            // Comisión del cobro (Contabilidad.Comision): se revierte igual que el cobro. Si falla, la amortización
            // igual queda anulada (compra_venta ya la revirtió) y se avisa.
            JSONArray comisiones = Comision.deCobro(key_caja_detalle);
            if (comisiones.length() > 0) {
                try {
                    JSONArray reversiones = new JSONArray();
                    for (int i = 0; i < comisiones.length(); i++) {
                        JSONObject c = comisiones.getJSONObject(i);
                        reversiones.put(new JSONObject(c.toString())
                                .put("key", SUtil.uuid())
                                .put("key_caja", cajaDestino.getString("key"))
                                .put("monto", c.getDouble("monto") * -1)
                                .put("descripcion", "ANULACION: " + c.optString("descripcion"))
                                .put("tipo", "reversion_comision")
                                .put("fecha_on", SUtil.now())
                                .put("fecha", SUtil.now())
                                .put("estado", 1)
                                .put("key_usuario", obj.getString("key_usuario")));
                    }
                    Comision.asentar(reversiones, cajaDestino, obj.getString("key_empresa"), obj.getString("key_usuario"), true);
                    conectInstance.insertArray(COMPONENT, reversiones);
                } catch (Exception ec) {
                    ec.printStackTrace();
                    obj.put("advertencia", "No se pudo revertir la comisión del cobro: " + ec.getMessage());
                }
            }

            obj.put("data", data);
            obj.put("estado", "exito");
            conectInstance.commit();
        } catch (Exception e) {
            e.printStackTrace();
            obj.put("estado", "error");
            obj.put("error", e.getMessage());
            if (conectInstance != null) {
                conectInstance.rollback();
            }
        } finally {
            if (conectInstance != null) {
                conectInstance.close();
            }
        }
    }

    public static void anular(JSONObject obj, SSSessionAbstract session, String tipo) {
        ConectInstance conectInstance = null;

        try {
            conectInstance = new ConectInstance();
            conectInstance.Transacction();

            String key_compra_venta = obj.optString("key_compra_venta");
            String quien_anulo = obj.optString("key_usuario");

            JSONObject detalles = CajaDetalle.getByKeyCompraVenta(key_compra_venta);

            if (detalles == null || detalles.isEmpty()) {
                throw new Exception("No se encontraron detalles para la compra venta: " + key_compra_venta);
            }

            // El punto de venta se obtiene de la caja donde se registró la venta original,
            // no de la caja activa de quien anula.
            String key_caja_original = detalles.getJSONObject(JSONObject.getNames(detalles)[0]).getString("key_caja");
            JSONObject cajaOriginal = Caja.getByKey(key_caja_original);
            String key_punto_venta = cajaOriginal.optString("key_punto_venta");

            // La reversión se registra en la caja actualmente ABIERTA de ese punto de
            // venta,
            // no necesariamente en la misma caja (ya cerrada) donde se hizo la venta.
            JSONObject cajasPuntoVenta = Caja.getByKeyPuntoVenta(key_punto_venta);
            JSONObject cajaDestino = null;
            if (cajasPuntoVenta != null && !cajasPuntoVenta.isEmpty()) {
                for (String k : JSONObject.getNames(cajasPuntoVenta)) {
                    JSONObject c = cajasPuntoVenta.getJSONObject(k);
                    if (c.optInt("estado", 0) == 1) {
                        cajaDestino = c;
                        break;
                    }
                }
            }
            if (cajaDestino == null) {
                throw new Exception("No hay una caja abierta para el punto de venta de la venta original");
            }
            String key_caja_destino = cajaDestino.getString("key");

            // Venta pagada con tarjeta (pasarela Cybersource): primero se devuelve el dinero; si Cybersource no lo
            // acepta, no se anula nada. Reintentar es seguro (los pagos ya devueltos se saltan).
            if (tipo.equals("venta") && tienePagoConTarjeta(detalles)) {
                cybersource(new JSONObject().put("component", "link_pago").put("type", "reembolsar_venta")
                        .put("key_compra_venta", key_compra_venta).put("key_empresa", cajaOriginal.getString("key_empresa")));
            }

            obj.put("caja_detalle", detalles);
            obj.put("key_punto_venta", key_punto_venta);

            JSONObject empresaTipoPago = EmpresaTipoPago.getAll(obj.getString("key_empresa"));
            obj.put("component", "compra_venta");
            obj.put("empresa_tipo_pago", empresaTipoPago);

            // System.out.println("Anulando " + tipo + " con data: " + obj);
            JSONObject data = SocketCliente.sendSinc("compra_venta", obj);
            System.out.println("Respuesta de anulación de " + tipo + ": " + data);

            if (data.getString("estado").equals("error")) {
                throw new Exception(data.optString("error", "Error al anular la " + tipo + " en compra venta"));
            }

            System.out.println("printtt");
            System.out.println("");

            if (detalles != null && !detalles.isEmpty()) {
                for (int i = 0; i < JSONObject.getNames(detalles).length; i++) {
                    String key = JSONObject.getNames(detalles)[i];
                    JSONObject detalle = detalles.getJSONObject(key);

                    detalle.put("key_caja", key_caja_destino);
                    detalle.put("monto", detalle.getDouble("monto") * -1);
                    detalle.put("descripcion", "ANULACION: " + detalle.optString("descripcion"));
                    detalle.put("tipo", "anulacion_" + tipo);
                    detalle.put("key_compra_venta", key_compra_venta);
                    detalle.put("fecha_on", SUtil.now());
                    detalle.put("key", SUtil.uuid());

                    JSONObject datos_anulacion = obj.optJSONObject("datos_anulacion");
                    detalle.put("datos_anulacion", datos_anulacion);
                    conectInstance.insertArray(COMPONENT, new JSONArray().put(detalle));
                }
            }

            obj.put("estado", "exito");
            // System.out.println("Anulación de " + tipo + " exitosa: " + key_compra_venta);
            conectInstance.commit();
        } catch (Exception e) {
            e.printStackTrace();
            // System.out.println("Error al anular la " + tipo + ": " + e.getMessage());
            obj.put("estado", "error");
            obj.put("error", e.getMessage());
            conectInstance.rollback();
        } finally {
            if (conectInstance != null) {
                conectInstance.close();
            }
        }
    }

    /** ¿Algún movimiento de la venta se pagó con un tipo de pago de pasarela Cybersource? */
    private static boolean tienePagoConTarjeta(JSONObject detalles) throws Exception {
        for (String k : JSONObject.getNames(detalles)) {
            JSONObject etp = EmpresaTipoPago.getByKey(detalles.getJSONObject(k).optString("key_empresa_tipo_pago"));
            if (etp != null && !etp.optString("key_pasarela_empresa", "").isEmpty() && esPasarelaCybersource(etp.getString("key_pasarela_empresa")))
                return true;
        }
        return false;
    }

    public static void amortizarCuotaComprass(JSONObject obj, SSSessionAbstract session) {
        ConectInstance conectInstance = null;
        System.out.println("eeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeee" + obj);

        try {

            conectInstance = new ConectInstance();
            conectInstance.Transacction();

            String key_empresa = obj.getString("key_empresa");
            String key_caja = obj.getString("key_caja");
            String key_usuario = obj.getString("key_usuario");
            JSONArray cuotas = obj.optJSONArray("cuotas");

            JSONObject tiposPago = obj.getJSONObject("tipos_pago");
            System.out.println("eeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeee tipos_pago: " + tiposPago);

            JSONArray cajaDetalle = new JSONArray();
            for (int i = 0; i < JSONObject.getNames(obj.getJSONObject("tipos_pago")).length; i++) {
                String key = JSONObject.getNames(obj.getJSONObject("tipos_pago"))[i];
                JSONObject value = obj.getJSONObject("tipos_pago").getJSONObject(key);
                JSONObject empresaTipoPago = EmpresaTipoPago.getByKey(key);
                empresaTipoPago.put("monto_nacional", value.optDouble("monto_nacional"));
                empresaTipoPago.put("monto_extranjera", value.optDouble("monto_extranjera"));

                double tipo_cambio = value.optDouble("monto_nacional")
                        / value.optDouble("monto_extranjera", value.optDouble("monto_nacional"));
                tipo_cambio = Math.round(tipo_cambio * 1000000.0) / 1000000.0; // 6 decimales: con 2 las tasas < 1 quedaban en 0.00

                JSONObject det = new JSONObject();
                det.put("key", SUtil.uuid());
                det.put("key_caja", key_caja);
                det.put("key_empresa_tipo_pago", empresaTipoPago.getString("key"));
                det.put("key_tipo_pago", empresaTipoPago.getString("key_tipo_pago"));
                det.put("monto", value.getDouble("monto_extranjera"));
                det.put("key_moneda", empresaTipoPago.getString("key_moneda"));
                det.put("tipo_cambio", tipo_cambio);
                det.put("descripcion", obj.optString("descripcion"));
                det.put("tipo", "amortizacion_compra");
                det.put("fecha", SUtil.now());
                det.put("fecha_on", SUtil.now());
                det.put("estado", 1);
                det.put("key_usuario", key_usuario);
                // det.put("key_comprobante", key_comprobante);
                // det.put("codigo_comprobante", codigo_comprobante);
                // det.put("data", info);

                cajaDetalle.put(det);

            }

            obj.put("component", "compra_venta");
            JSONObject response = SocketCliente.sendSinc("compra_venta", obj);
            // System.out.println(response);

            if (!response.getString("estado").equals("exito")) {
                throw new Exception(response.optString("error", "Error al registrar la compra"));
            }

            // conectInstance.insertArray("caja_detalle", cajaDetalle);

            conectInstance.commit();
        } catch (Exception e) {
            e.printStackTrace();
            obj.put("estado", "error");
            obj.put("error", e.getMessage());
            conectInstance.rollback();
        } finally {
            if (conectInstance != null) {
                conectInstance.close();
            }
        }
    }

    public static void amortizarCuotaCompra(JSONObject obj, SSSessionAbstract session) {
        ConectInstance conectInstance = null;
        JSONArray consumidos = new JSONArray();
        String referenciaTarjeta = null;

        try {

            conectInstance = new ConectInstance();
            conectInstance.Transacction();

            String key_empresa = obj.getString("key_empresa");
            String key_caja = obj.getString("key_caja");
            String key_usuario = obj.getString("key_usuario");

            // 🚀 CORRECCIÓN AQUÍ
            JSONObject data = obj.getJSONObject("data");
            JSONObject tiposPago = data.getJSONObject("tipos_pago");
            JSONArray cuotas = data.optJSONArray("cuotas");

            System.out.println("cuotas: " + cuotas);
            System.out.println("tipos_pago: " + tiposPago);
            System.out.println("aaaaaaaaaas: " + obj);

            JSONArray cajaDetalle = new JSONArray();
            JSONArray tarjetas = new JSONArray();

            String[] names = JSONObject.getNames(tiposPago);

            for (String key : names) {

                JSONObject value = tiposPago.getJSONObject(key);
                JSONObject empresaTipoPago = EmpresaTipoPago.getByKey(key);
                // Tarjeta (Cybersource): el cobro ya está aprobado (link o cobro automático); se verifica y se marca como usado.
                JSONObject pagoTarjeta = null;
                if (!empresaTipoPago.optString("key_pasarela_empresa", "").isEmpty() && esPasarelaCybersource(empresaTipoPago.getString("key_pasarela_empresa"))) {
                    pagoTarjeta = value.optJSONObject("pago_tarjeta");
                    if (pagoTarjeta == null || pagoTarjeta.optString("key").isEmpty())
                        throw new Exception("Falta el pago con tarjeta aprobado para \"" + empresaTipoPago.optString("descripcion") + "\"");
                    tarjetas.put(new JSONObject().put("key", pagoTarjeta.getString("key")).put("monto", value.optDouble("monto_extranjera", value.getDouble("monto_nacional"))));
                }

                value.put("key_cuenta_contable", empresaTipoPago.getString("key_cuenta_contable"));
                value.put("empresa_tipo_pago", empresaTipoPago);

                double tipo_cambio = value.optDouble("monto_nacional")
                        / value.optDouble("monto_extranjera", value.optDouble("monto_nacional"));
                tipo_cambio = Math.round(tipo_cambio * 1000000.0) / 1000000.0; // 6 decimales: con 2 las tasas < 1 quedaban en 0.00

                JSONObject det = new JSONObject();
                det.put("key", SUtil.uuid());
                det.put("key_caja", key_caja);
                det.put("key_empresa_tipo_pago", empresaTipoPago.getString("key"));
                det.put("key_tipo_pago", empresaTipoPago.getString("key_tipo_pago"));
                det.put("monto", value.getDouble("monto_extranjera"));
                det.put("key_moneda", empresaTipoPago.getString("key_moneda"));
                det.put("tipo_cambio", tipo_cambio);
                det.put("descripcion", value.optString("referencia", "").isEmpty() ? "Amortización de cuota de compra" : value.getString("referencia"));
                if (pagoTarjeta != null) det.put("data", new JSONObject().put("pago_tarjeta", pagoTarjeta.getString("key")));
                // Cuotas de una venta conocida (tienda web): el movimiento queda ligado a la venta, así anular la venta
                // también lo revierte y devuelve el cobro con tarjeta.
                if (!data.optString("key_compra_venta", "").isEmpty()) det.put("key_compra_venta", data.getString("key_compra_venta"));
                // det.put("descripcion", obj.optString("descripcion"));
                // det.put("descripcion", data.optString("descripcion"));

                det.put("tipo", "amortizacion_compra");
                det.put("fecha", SUtil.now());
                det.put("fecha_on", SUtil.now());
                det.put("estado", 1);
                det.put("key_usuario", key_usuario);

                // Enlaza esta amortización con su caja_detalle para poder revertirla luego
                // (Anular Amortización)
                value.put("key_caja_detalle", det.getString("key"));

                cajaDetalle.put(det);
            }

            // Cada cobro con tarjeta queda marcado como usado (misma empresa, aprobado, mismo monto, no usado antes) con la
            // venta de las cuotas si se conoce (así anular la venta también lo devuelve) o con este movimiento de caja.
            referenciaTarjeta = data.optString("key_compra_venta", "").isEmpty() ? cajaDetalle.getJSONObject(0).getString("key") : data.getString("key_compra_venta");
            for (int i = 0; i < tarjetas.length(); i++) {
                JSONObject tj = tarjetas.getJSONObject(i);
                cybersource(new JSONObject().put("component", "link_pago").put("type", "consumir").put("key", tj.getString("key"))
                        .put("key_empresa", key_empresa).put("monto", tj.getDouble("monto")).put("key_compra_venta", referenciaTarjeta));
                consumidos.put(tj.getString("key"));
            }

            System.out.println("obj: " + obj);

            obj.put("component", "compra_venta");
            JSONObject response = SocketCliente.sendSinc("compra_venta", obj);

            if (!response.getString("estado").equals("exito")) {
                throw new Exception(response.optString("error", "Error al registrar la compra"));
            }

            // compra_venta decide si las cuotas son de una compra o de una venta (por la compra_venta de la cuota) y
            // devuelve su asiento. El movimiento se inserta recién ahora para guardarlo con el signo y el asiento
            // correctos: pagar a un proveedor sale de la caja (monto negativo); cobrar a un cliente entra.
            JSONObject respData = response.optJSONObject("data");
            String tipoCuotas = respData != null ? respData.optString("tipo", data.optString("tipo", "compra")) : data.optString("tipo", "compra");
            JSONObject asientoAmort = respData != null ? respData.optJSONObject("asiento_contable") : null;
            // Ventas o compras de las cuotas cobradas (las devuelve compra_venta): con una sola, el movimiento queda
            // ligado a ella y anular la venta también revierte el cobro; con varias, se guardan en data y compra_venta
            // pide anular el cobro antes que la venta.
            JSONArray keysCompraVenta = respData != null ? respData.optJSONArray("keys_compra_venta") : null;
            for (int i = 0; i < cajaDetalle.length(); i++) {
                JSONObject det = cajaDetalle.getJSONObject(i);
                if (keysCompraVenta != null && keysCompraVenta.length() == 1 && det.optString("key_compra_venta", "").isEmpty())
                    det.put("key_compra_venta", keysCompraVenta.getString(0));
                if (keysCompraVenta != null && keysCompraVenta.length() > 1) {
                    JSONObject d = det.optJSONObject("data") != null ? det.getJSONObject("data") : new JSONObject();
                    det.put("data", d.put("keys_compra_venta", keysCompraVenta));
                }
                if ("compra".equals(tipoCuotas)) det.put("monto", -Math.abs(det.getDouble("monto")));
                if (asientoAmort != null && !asientoAmort.optString("key").isEmpty()) {
                    det.put("key_comprobante", asientoAmort.getString("key"));
                    det.put("codigo_comprobante", asientoAmort.optString("codigo"));
                }
            }
            conectInstance.insertArray("caja_detalle", cajaDetalle);

            // Comisión del tipo de pago (solo al cobrar a un cliente). Si falla, el cobro igual queda y se avisa.
            if (!"compra".equals(tipoCuotas)) {
                JSONArray comisiones = new JSONArray();
                for (int i = 0; i < names.length; i++) {
                    JSONObject value = tiposPago.getJSONObject(names[i]);
                    JSONObject c = Comision.movimiento(value.getJSONObject("empresa_tipo_pago"), cajaDetalle.getJSONObject(i),
                            value.optDouble("monto_nacional", 0));
                    if (c != null) comisiones.put(c);
                }
                if (comisiones.length() > 0) {
                    try {
                        Comision.asentar(comisiones, Caja.getByKey(key_caja), key_empresa, key_usuario, false);
                        conectInstance.insertArray("caja_detalle", comisiones);
                    } catch (Exception ec) {
                        ec.printStackTrace();
                        obj.put("advertencia", "No se pudo registrar la comisión del cobro: " + ec.getMessage());
                    }
                }
            }

            obj.put("estado", "exito");
            conectInstance.commit();

        } catch (Exception e) {
            e.printStackTrace();
            obj.put("estado", "error");
            obj.put("error", e.getMessage());
            if (conectInstance != null) conectInstance.rollback();
            for (int i = 0; i < consumidos.length(); i++) {
                try {
                    cybersource(new JSONObject().put("component", "link_pago").put("type", "liberar")
                            .put("key", consumidos.getString(i)).put("key_compra_venta", referenciaTarjeta));
                } catch (Exception e2) {
                    e2.printStackTrace();
                }
            }
        } finally {
            if (conectInstance != null) {
                conectInstance.close();
            }
        }
    }

    public static void traspaso(JSONObject obj, SSSessionAbstract session) {
        ConectInstance conectInstance = null;
        try {
            conectInstance = new ConectInstance();
            conectInstance.Transacction();
            JSONObject data = obj.getJSONObject("data");
            String keyCaja = data.getString("key_caja");
            JSONObject caja = Caja.getByKey(keyCaja);
            data.put("caja", caja);
            String key_empresa_tipo_pago_origen = data.getString("key_empresa_tipo_pago_origen");
            String key_empresa_tipo_pago_destino = data.getString("key_empresa_tipo_pago_destino");
            double monto_origen = data.getDouble("monto_origen");
            double monto_destino = data.getDouble("monto_destino");
            JSONObject empresaTipoPagoOrigen = EmpresaTipoPago.getByKey(key_empresa_tipo_pago_origen);
            JSONObject empresaTipoPagoDestino = EmpresaTipoPago.getByKey(key_empresa_tipo_pago_destino);
            double tipo_cambio = monto_origen / monto_destino;
            tipo_cambio = Math.round(tipo_cambio * 1000000.0) / 1000000.0; // 6 decimales: con 2 las tasas < 1 quedaban en 0.00
            JSONArray cajaDetalle = new JSONArray();
            JSONObject detalle1 = new JSONObject();
            detalle1.put("key", SUtil.uuid());
            detalle1.put("key_caja", keyCaja);
            detalle1.put("empresa_tipo_pago", empresaTipoPagoOrigen);
            detalle1.put("key_empresa_tipo_pago", empresaTipoPagoOrigen.getString("key"));
            detalle1.put("key_tipo_pago", empresaTipoPagoOrigen.getString("key_tipo_pago"));
            detalle1.put("tipo_pago", empresaTipoPagoOrigen);
            detalle1.put("monto", monto_origen * -1);
            detalle1.put("key_moneda", empresaTipoPagoOrigen.getString("key_moneda"));
            detalle1.put("tipo_cambio", tipo_cambio);
            detalle1.put("descripcion", data.optString("descripcion"));
            detalle1.put("tipo", "traspaso");
            detalle1.put("fecha", SUtil.now());
            detalle1.put("fecha_on", SUtil.now());
            detalle1.put("estado", 1);
            detalle1.put("key_usuario", data.getString("key_usuario"));
            // detalle1.put("key_comprobante", key_comprobante);
            // det.put("codigo_comprobante", codigo_comprobante);
            // det.put("data", info);
            JSONObject detalle2 = new JSONObject();
            detalle2.put("key", SUtil.uuid());
            detalle2.put("key_caja", keyCaja);
            detalle2.put("empresa_tipo_pago", empresaTipoPagoDestino);
            detalle2.put("key_empresa_tipo_pago", empresaTipoPagoDestino.getString("key"));
            detalle2.put("key_tipo_pago", empresaTipoPagoDestino.getString("key_tipo_pago"));
            detalle2.put("tipo_pago", empresaTipoPagoDestino);
            detalle2.put("monto", monto_destino);
            detalle2.put("key_moneda", empresaTipoPagoDestino.getString("key_moneda"));
            detalle2.put("tipo_cambio", tipo_cambio);
            detalle2.put("descripcion", data.optString("descripcion"));
            detalle2.put("tipo", "traspaso");
            detalle2.put("fecha", SUtil.now());
            detalle2.put("fecha_on", SUtil.now());
            detalle2.put("estado", 1);
            detalle2.put("key_usuario", data.getString("key_usuario"));
            cajaDetalle.put(detalle1);
            cajaDetalle.put(detalle2);
            data.put("caja_detalle", cajaDetalle);
            JSONObject send = new JSONObject();
            send.put("component", "asiento_contable");
            send.put("type", "traspaso_caja");
            send.put("data", data);
            JSONObject response = SocketCliente.sendSinc("contabilidad", send);
            if (!response.getString("estado").equals("exito")) {
                throw new Exception(response.optString("error", "Error al registrar la compra"));
            }
            data = response.getJSONObject("data");
            for (int i = 0; i < cajaDetalle.length(); i++) {
                JSONObject detalle = cajaDetalle.getJSONObject(i);
                detalle.put("key_comprobante", data.getJSONObject("asiento_contable").getString("key"));
                detalle.put("codigo_comprobante", data.getJSONObject("asiento_contable").getString("codigo"));
            }
            conectInstance.insertArray("caja_detalle", cajaDetalle);
            conectInstance.commit();
        } catch (Exception e) {
            e.printStackTrace();
            obj.put("estado", "error");
            obj.put("error", e.getMessage());
            conectInstance.rollback();
        } finally {
            if (conectInstance != null) {
                conectInstance.close();
            }
        }
    }

    public static void compra(JSONObject obj, SSSessionAbstract session) {
        ConectInstance conectInstance = null;
        try {
            conectInstance = new ConectInstance();
            conectInstance.Transacction();
            JSONObject data = obj.getJSONObject("data");
            String keyCaja = data.getString("key_caja");
            JSONObject caja = Caja.getByKey(keyCaja);
            data.put("caja", caja);
            String key_compra_venta = SUtil.uuid();
            JSONArray cajaDetalle = new JSONArray();
            for (int i = 0; i < JSONObject.getNames(data.getJSONObject("tipos_pago")).length; i++) {
                String key = JSONObject.getNames(data.getJSONObject("tipos_pago"))[i];
                JSONObject value = data.getJSONObject("tipos_pago").getJSONObject(key);
                // System.out.println(value);
                JSONObject empresaTipoPago = EmpresaTipoPago.getByKey(key);
                empresaTipoPago.put("monto_nacional", value.optDouble("monto_nacional"));
                empresaTipoPago.put("monto_extranjera", value.optDouble("monto_extranjera"));
                value.put("empresa_tipo_pago", empresaTipoPago);
                double tipo_cambio = value.optDouble("monto_nacional")
                        / value.optDouble("monto_extranjera", value.optDouble("monto_nacional"));
                tipo_cambio = Math.round(tipo_cambio * 1000000.0) / 1000000.0; // 6 decimales: con 2 las tasas < 1 quedaban en 0.00
                JSONObject det = new JSONObject();
                det.put("key", SUtil.uuid());
                det.put("key_caja", keyCaja);
                det.put("key_empresa_tipo_pago", empresaTipoPago.getString("key"));
                det.put("key_tipo_pago", empresaTipoPago.getString("key_tipo_pago"));
                det.put("tipo_pago", empresaTipoPago);
                det.put("monto", value.getDouble("monto_extranjera") * -1);
                det.put("key_moneda", empresaTipoPago.getString("key_moneda"));
                det.put("tipo_cambio", tipo_cambio);
                det.put("descripcion", value.optString("referencia"));
                det.put("tipo", "compra");
                det.put("fecha", SUtil.now());
                det.put("fecha_on", SUtil.now());
                det.put("estado", 1);
                det.put("key_usuario", data.getString("key_usuario"));
                det.put("key_compra_venta", key_compra_venta);
                // det.put("key_comprobante", key_comprobante);
                // det.put("codigo_comprobante", codigo_comprobante);
                // det.put("data", info);
                cajaDetalle.put(det);
            }

            System.out.println(cajaDetalle);
            caja.put("detalle", cajaDetalle);
            data.put("key_compra_venta", key_compra_venta);
            JSONObject send = new JSONObject();
            send.put("component", "compra_venta");
            send.put("type", "compraCaja");
            send.put("data", data);
            JSONObject response = SocketCliente.sendSinc("compra_venta", send);
            System.out.println("******************************");
            System.out.println(response);
            if (response.getString("estado").equals("error")) {
                throw new Exception(response.optString("error", "Error al registrar la compra"));
            }
            data = response.getJSONObject("data");
            System.out.println("******************************");
            System.out.println("******************************");
            System.out.println(data);

            JSONObject asientoContable = data.getJSONObject("asiento_contable");
            System.out.println("******************************");
            System.out.println("******************************");
            System.out.println(asientoContable);
            for (int i = 0; i < cajaDetalle.length(); i++) {
                JSONObject det = cajaDetalle.getJSONObject(i);
                det.put("key_comprobante", asientoContable.getString("key"));
                det.put("codigo_comprobante", asientoContable.getString("codigo"));
            }
            System.out.println("******************************");
            System.out.println("******************************");
            System.out.println("******************************");

            System.out.println(cajaDetalle);

            conectInstance.insertArray(COMPONENT, cajaDetalle);
            conectInstance.commit();
        } catch (Exception e) {
            e.printStackTrace();
            obj.put("estado", "error");
            obj.put("error", e.getMessage());
            conectInstance.rollback();
        } finally {
            if (conectInstance != null) {
                conectInstance.close();
            }
        }
    }

    public static void venta(JSONObject obj, SSSessionAbstract session) {
        ConectInstance conectInstance = null;
        JSONArray tarjetas = new JSONArray();
        JSONArray consumidos = new JSONArray();
        String keyCompraVentaEnCurso = null;
        try {
            conectInstance = new ConectInstance();
            conectInstance.Transacction();
            JSONObject data = obj.getJSONObject("data");
            String keyCaja = data.getString("key_caja");
            JSONObject caja = Caja.getByKey(keyCaja);
            data.put("caja", caja);
            exigirVentaEnCaja(data.optJSONArray("detalle"), caja);
            String key_compra_venta = SUtil.uuid();
            boolean pasarela = false;
            keyCompraVentaEnCurso = key_compra_venta;
            JSONArray cajaDetalle = new JSONArray();
            // Carga histórica (sync con Calistenia): los pagos, la venta y el comprobante van con la fecha contable del
            // mes que se carga (compra_venta y contabilidad la leen del mismo data). Sin ella, la fecha de hoy.
            String fechaContable = data.optString("fecha_contable", "");
            String fechaPago = fechaContable.matches("\\d{4}-\\d{2}-\\d{2}[ T]\\d{2}:\\d{2}:\\d{2}.*") ? fechaContable.replace(' ', 'T') : null;
            for (int i = 0; i < JSONObject.getNames(data.getJSONObject("tipos_pago")).length; i++) {
                String key = JSONObject.getNames(data.getJSONObject("tipos_pago"))[i];
                JSONObject value = data.getJSONObject("tipos_pago").getJSONObject(key);
                // Si el tipo de pago es mayor a 0
                JSONObject empresaTipoPago = EmpresaTipoPago.getByKey(key);
                empresaTipoPago.put("monto_nacional", value.optDouble("monto_nacional"));
                empresaTipoPago.put("monto_extranjera", value.optDouble("monto_extranjera"));

                if (empresaTipoPago.has("key_pasarela_empresa")
                        && !empresaTipoPago.optString("key_pasarela_empresa").equals("")) {
                    // Tarjeta (Cybersource): el pago ya está aprobado antes de aceptar; se verifica abajo y la venta se
                    // registra directo. Las demás pasarelas (QR) siguen yendo a cotización hasta confirmar el pago.
                    if (esPasarelaCybersource(empresaTipoPago.getString("key_pasarela_empresa"))) {
                        JSONObject pago = value.optJSONObject("pago_tarjeta");
                        if (pago == null || pago.optString("key").isEmpty()) {
                            throw new Exception("Falta el pago con tarjeta aprobado para \"" + empresaTipoPago.optString("descripcion") + "\"");
                        }
                        // Monto en la moneda del tipo de pago (BOB, la del cobro en Cybersource), no en la moneda base de la empresa.
                        tarjetas.put(new JSONObject().put("key", pago.getString("key")).put("monto", value.optDouble("monto_extranjera", value.getDouble("monto_nacional"))));
                    } else {
                        pasarela = true;
                    }
                }

                value.put("empresa_tipo_pago", empresaTipoPago);

                double tipo_cambio = value.optDouble("monto_nacional")
                        / value.optDouble("monto_extranjera", value.optDouble("monto_nacional"));
                tipo_cambio = Math.round(tipo_cambio * 1000000.0) / 1000000.0; // 6 decimales: con 2 las tasas < 1 quedaban en 0.00

                JSONObject det = new JSONObject();
                det.put("key", SUtil.uuid());
                det.put("key_caja", keyCaja);
                det.put("key_empresa_tipo_pago", empresaTipoPago.getString("key"));
                det.put("key_tipo_pago", empresaTipoPago.getString("key_tipo_pago"));
                det.put("monto", value.getDouble("monto_extranjera"));
                det.put("key_moneda", empresaTipoPago.getString("key_moneda"));
                det.put("tipo_cambio", tipo_cambio);
                // det.put("descripcion", data.optString("descripcion"));
                det.put("descripcion", value.optString("referencia"));
                det.put("tipo", "venta");
                det.put("fecha", fechaPago != null ? fechaPago : SUtil.now());
                det.put("fecha_on", fechaPago != null ? fechaPago : SUtil.now());
                det.put("estado", 1);
                det.put("key_usuario", data.getString("key_usuario"));
                det.put("key_compra_venta", key_compra_venta);
                // det.put("key_comprobante", key_comprobante);
                // det.put("codigo_comprobante", codigo_comprobante);
                // det.put("data", info);

                cajaDetalle.put(det);
            }

            if (pasarela && tarjetas.length() > 0) {
                throw new Exception("No se puede combinar el pago con tarjeta con otra pasarela (QR) en la misma venta");
            }
            if (pasarela) {
                // Enviamos a cotizacion si es que tiene pasarela hasta que se confirme el pago
                JSONObject cotizacion = new JSONObject();
                cotizacion.put("key_caja", keyCaja);
                cotizacion.put("key_empresa", caja.getString("key_empresa"));
                cotizacion.put("descripcion", "sad");
                cotizacion.put("observacion", "asdasd");
                cotizacion.put("data", obj.getJSONObject("data"));
                Cotizacion.registro(new JSONObject().put("data", cotizacion), session);

                return;
            }

            // Cada pago con tarjeta queda marcado en Cybersource como usado por esta venta (aprobado, misma empresa,
            // mismo monto y no usado antes). Si algo falla después, se libera en el catch.
            String key_empresa_caja = caja.getString("key_empresa");
            for (int i = 0; i < tarjetas.length(); i++) {
                JSONObject t = tarjetas.getJSONObject(i);
                cybersource(new JSONObject().put("component", "link_pago").put("type", "consumir").put("key", t.getString("key"))
                        .put("key_empresa", key_empresa_caja).put("monto", t.getDouble("monto")).put("key_compra_venta", key_compra_venta));
                consumidos.put(t.getString("key"));
            }

            caja.put("detalle", cajaDetalle);

            data.put("key_compra_venta", key_compra_venta);

            JSONObject send = new JSONObject();
            send.put("component", "compra_venta");
            send.put("type", "ventaCaja");
            send.put("data", data);

            JSONObject response = SocketCliente.sendSinc("compra_venta", send);
            // System.out.println(response);

            if (!response.getString("estado").equals("exito")) {
                throw new Exception(response.optString("error", "Error al registrar la compra"));
            }

            data = response.getJSONObject("data");

            JSONObject asientoContable = data.getJSONObject("asiento_contable");

            for (int i = 0; i < cajaDetalle.length(); i++) {
                JSONObject det = cajaDetalle.getJSONObject(i);
                det.put("key_comprobante", asientoContable.getString("key"));
                det.put("codigo_comprobante", asientoContable.getString("codigo"));
            }

            conectInstance.insertArray(COMPONENT, cajaDetalle);

            // Comisión del tipo de pago (tarjeta): movimiento negativo y su comprobante. Si falla, la venta igual queda
            // (compra_venta ya la registró) y se avisa.
            JSONArray comisiones = new JSONArray();
            JSONObject tiposPagoVenta = obj.getJSONObject("data").getJSONObject("tipos_pago");
            for (int i = 0; i < cajaDetalle.length(); i++) {
                JSONObject det = cajaDetalle.getJSONObject(i);
                JSONObject value = tiposPagoVenta.getJSONObject(det.getString("key_empresa_tipo_pago"));
                JSONObject c = Comision.movimiento(value.getJSONObject("empresa_tipo_pago"), det, value.optDouble("monto_nacional", 0));
                if (c == null) continue;
                JSONObject pago = value.optJSONObject("pago_tarjeta");
                if (pago != null && !pago.optString("key").isEmpty()) c.getJSONObject("data").put("pago_tarjeta", pago.getString("key"));
                comisiones.put(c);
            }
            if (comisiones.length() > 0) {
                try {
                    Comision.asentar(comisiones, caja, caja.getString("key_empresa"), obj.getJSONObject("data").getString("key_usuario"), false);
                    conectInstance.insertArray(COMPONENT, comisiones);
                } catch (Exception ec) {
                    ec.printStackTrace();
                    obj.put("advertencia", "No se pudo registrar la comisión del cobro: " + ec.getMessage());
                }
            }

            conectInstance.commit();
        } catch (Exception e) {
            e.printStackTrace();
            obj.put("estado", "error");
            obj.put("error", e.getMessage());
            conectInstance.rollback();
            for (int i = 0; i < consumidos.length(); i++) {
                try {
                    cybersource(new JSONObject().put("component", "link_pago").put("type", "liberar")
                            .put("key", consumidos.getString(i)).put("key_compra_venta", keyCompraVentaEnCurso));
                } catch (Exception e2) {
                    e2.printStackTrace();
                }
            }
        } finally {
            if (conectInstance != null) {
                conectInstance.close();
            }
        }
    }

    /** ¿La pasarela_empresa es de tipo "cybersource"? (la key viene de empresa_tipo_pago, no del cliente). */
    private static boolean esPasarelaCybersource(String key_pasarela_empresa) throws Exception {
        JSONObject pe = SPGConect.ejecutarConsultaObject("select get_by_key('pasarela_empresa','" + key_pasarela_empresa.replace("'", "") + "') as json");
        return pe != null && "cybersource".equals(pe.optString("key_pasarela"));
    }

    /** Llama al microservicio cybersource por la red interna (config "cybersource_api"). Lanza si responde error. */
    private static JSONObject cybersource(JSONObject req) throws Exception {
        String api = "http://192.168.5.56:30056/api";
        try {
            api = Servisofts.SConfig.getJSON().optString("cybersource_api", api);
        } catch (Exception e) {
        }
        java.net.HttpURLConnection con = (java.net.HttpURLConnection) new java.net.URL(api).openConnection();
        con.setRequestMethod("POST");
        con.setConnectTimeout(10000);
        con.setReadTimeout(30000);
        con.setDoOutput(true);
        con.setRequestProperty("Content-Type", "application/json");
        try (java.io.OutputStream out = con.getOutputStream()) {
            out.write(req.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));
        }
        java.io.InputStream in = con.getResponseCode() >= 400 ? con.getErrorStream() : con.getInputStream();
        java.io.ByteArrayOutputStream buf = new java.io.ByteArrayOutputStream();
        if (in != null) in.transferTo(buf);
        con.disconnect();
        JSONObject resp;
        try {
            resp = new JSONObject(buf.toString("UTF-8"));
        } catch (Exception e) {
            throw new Exception("No se pudo verificar el pago con tarjeta (servicio de pagos no disponible)");
        }
        if (!"exito".equals(resp.optString("estado"))) throw new Exception(resp.optString("error", "No se pudo verificar el pago con tarjeta"));
        return resp;
    }

    /** Cache por empresa de los productos que no se venden en caja: {t: ms, data: {key_punto_venta, modelos[]}}. */
    private static final java.util.Map<String, JSONObject> soloWebCache = new java.util.concurrent.ConcurrentHashMap<>();

    /**
     * Productos con "Vender en caja" desmarcado (inventario modelo.venta_caja = false): solo se venden en el punto de
     * venta de la tienda web. La lista la da serp (/tienda/solo_web); si serp no responde no se bloquea la venta.
     */
    private static void exigirVentaEnCaja(JSONArray detalle, JSONObject caja) throws Exception {
        if (detalle == null || detalle.length() == 0 || caja == null) return;
        String key_empresa = caja.optString("key_empresa");
        JSONObject c = soloWebCache.get(key_empresa);
        if (c == null || System.currentTimeMillis() - c.optLong("t") > 60000) {
            try {
                String api = "http://192.168.5.48:30048/rest/tienda/solo_web/";
                try {
                    api = Servisofts.SConfig.getJSON().optString("serp_solo_web_api", api);
                } catch (Exception e) {
                }
                java.net.HttpURLConnection con = (java.net.HttpURLConnection) new java.net.URL(api + java.net.URLEncoder.encode(key_empresa, "UTF-8")).openConnection();
                con.setConnectTimeout(3000);
                con.setReadTimeout(10000);
                java.io.ByteArrayOutputStream buf = new java.io.ByteArrayOutputStream();
                try (java.io.InputStream in = con.getInputStream()) {
                    in.transferTo(buf);
                }
                JSONObject d = new JSONObject(buf.toString("UTF-8"));
                if (d.has("error")) throw new Exception(d.getString("error"));
                c = new JSONObject().put("t", System.currentTimeMillis()).put("data", d);
                soloWebCache.put(key_empresa, c);
            } catch (Exception e) {
                e.printStackTrace();
                if (c == null) return;
            }
        }
        JSONObject d = c.getJSONObject("data");
        if (d.optString("key_punto_venta").equals(caja.optString("key_punto_venta"))) return;
        // serp también devuelve los puntos de venta del sync con el sistema antiguo de Calistenia.
        JSONArray pvs = d.optJSONArray("puntos_venta");
        if (pvs != null) for (int i = 0; i < pvs.length(); i++) if (pvs.optString(i).equals(caja.optString("key_punto_venta"))) return;
        JSONArray modelos = d.optJSONArray("modelos");
        if (modelos == null || modelos.length() == 0) return;
        java.util.Set<String> bloqueados = new java.util.HashSet<>();
        for (int i = 0; i < modelos.length(); i++) bloqueados.add(modelos.optString(i));
        for (int i = 0; i < detalle.length(); i++) {
            JSONObject it = detalle.optJSONObject(i);
            if (it != null && bloqueados.contains(it.optString("key_modelo")))
                throw new Exception("\"" + it.optString("descripcion", "Producto") + "\" no se vende en caja (solo en la tienda web)");
        }
    }

    public static void venta2(JSONObject obj) {
        ConectInstance conectInstance = null;
        try {

            conectInstance = new ConectInstance();
            conectInstance.Transacction();

            // Inicio
            JSONObject data = obj.getJSONObject("data");
            String keyCaja = data.getString("key_caja");

            JSONObject caja = Caja.getByKey(keyCaja);
            data.put("caja", caja);

            String key_compra_venta = SUtil.uuid();

            JSONArray cajaDetalle = new JSONArray();
            for (int i = 0; i < JSONObject.getNames(data.getJSONObject("tipos_pago")).length; i++) {
                String key = JSONObject.getNames(data.getJSONObject("tipos_pago"))[i];
                JSONObject value = data.getJSONObject("tipos_pago").getJSONObject(key);
                // Si el tipo de pago es mayor a 0
                JSONObject empresaTipoPago = EmpresaTipoPago.getByKey(key);
                empresaTipoPago.put("monto_nacional", value.optDouble("monto_nacional"));
                empresaTipoPago.put("monto_extranjera", value.optDouble("monto_extranjera"));

                value.put("empresa_tipo_pago", empresaTipoPago);

                double tipo_cambio = value.optDouble("monto_nacional")
                        / value.optDouble("monto_extranjera", value.optDouble("monto_nacional"));
                tipo_cambio = Math.round(tipo_cambio * 1000000.0) / 1000000.0; // 6 decimales: con 2 las tasas < 1 quedaban en 0.00

                JSONObject det = new JSONObject();

                det.put("key", SUtil.uuid());
                det.put("key_caja", keyCaja);
                det.put("key_empresa_tipo_pago", empresaTipoPago.getString("key"));
                det.put("key_tipo_pago", empresaTipoPago.getString("key_tipo_pago"));

                det.put("tipo_pago", empresaTipoPago);
                det.put("monto", value.getDouble("monto_extranjera"));
                det.put("key_moneda", empresaTipoPago.getString("key_moneda"));
                det.put("tipo_cambio", tipo_cambio);
                det.put("descripcion", data.optString("descripcion"));
                det.put("tipo", "venta");
                det.put("fecha", SUtil.now());
                det.put("fecha_on", SUtil.now());
                det.put("estado", 1);
                det.put("key_usuario", data.getString("key_usuario"));
                det.put("key_compra_venta", key_compra_venta);
                // det.put("key_comprobante", key_comprobante);
                // det.put("codigo_comprobante", codigo_comprobante);
                // det.put("data", info);
                cajaDetalle.put(det);
            }
            caja.put("detalle", cajaDetalle);
            data.put("key_compra_venta", key_compra_venta);
            JSONObject send = new JSONObject();
            send.put("component", "compra_venta");
            send.put("type", "ventaCaja");
            send.put("data", data);

            JSONObject response = SocketCliente.sendSinc("compra_venta", send);
            // System.out.println(response);

            if (!response.getString("estado").equals("exito")) {
                throw new Exception(response.optString("error", "Error al registrar la compra"));
            }

            data = response.getJSONObject("data");

            JSONObject asientoContable = data.getJSONObject("asiento_contable");

            for (int i = 0; i < cajaDetalle.length(); i++) {
                JSONObject det = cajaDetalle.getJSONObject(i);
                det.put("key_comprobante", asientoContable.getString("key"));
                det.put("codigo_comprobante", asientoContable.getString("codigo"));
            }

            conectInstance.insertArray(COMPONENT, cajaDetalle);

            conectInstance.commit();
        } catch (Exception e) {
            e.printStackTrace();
            obj.put("estado", "error");
            obj.put("error", e.getMessage());
            conectInstance.rollback();
        } finally {
            if (conectInstance != null) {
                conectInstance.close();
            }
        }
    }

    public static void getAll(JSONObject obj, SSSessionAbstract session) {
        try {
            String consulta = "select get_all_caja_detalle('" + obj.getString("key_caja") + "') as json";
            JSONObject data = SPGConect.ejecutarConsultaObject(consulta);

            obj.put("data", data);
            obj.put("estado", "exito");
        } catch (Exception e) {
            obj.put("estado", "error");
            obj.put("error", e.getMessage());
            e.printStackTrace();
        }
    }

    public static JSONObject getMontoCaja(String key_caja) {
        try {
            String consulta = "select get_monto_caja('" + key_caja + "') as json";
            return SPGConect.ejecutarConsultaObject(consulta);
        } catch (Exception e) {
            e.printStackTrace();
            return null;
        }
    }

    public static JSONObject Apertura(String key_punto_venta, String key_caja, ConectInstance conectInstance)
            throws Exception {

        JSONObject last = Caja.getLast(key_punto_venta);

        if (last == null) {
            return new JSONObject().put("monto", 0);
        }
        if (!last.has("key")) {
            return new JSONObject().put("monto", 0);
        }
        double monto = 0;
        JSONArray puntoVentaTipoPagoMontos = Caja.getMontoCajaTipoPago(last.getString("key"));

        JSONArray detalle = new JSONArray();
        for (int i = 0; i < puntoVentaTipoPagoMontos.length(); i++) {
            JSONObject item = puntoVentaTipoPagoMontos.getJSONObject(i);
            JSONObject moneda = Contabilidad.getMoneda(last.getString("key_empresa"), item.getString("key_moneda"));

            JSONObject empresatipoPago = EmpresaTipoPago.getByKey(item.getString("key_empresa_tipo_pago"));

            if (empresatipoPago == null)
                continue;
            if (!empresatipoPago.getString("key_tipo_pago").equals("caja"))
                continue;
            // Si el tipo de pago es mayor a 0

            if (item.getDouble("monto") > 0) {
                JSONObject det = new JSONObject();

                monto += item.getDouble("monto");
                det.put("key", SUtil.uuid());
                det.put("key_caja", key_caja);
                det.put("key_tipo_pago", empresatipoPago.getString("key_tipo_pago"));
                det.put("key_empresa_tipo_pago", empresatipoPago.getString("key"));
                det.put("key_moneda", item.getString("key_moneda"));
                det.put("tipo_cambio", moneda.getDouble("tipo_cambio"));
                det.put("monto", item.getDouble("monto"));
                det.put("descripcion", "Apertura de caja " + empresatipoPago.getString("key_tipo_pago"));
                det.put("tipo", "apertura");
                det.put("fecha", SUtil.now());
                det.put("fecha_on", SUtil.now());
                det.put("estado", 1);

                detalle.put(det);
            }
        }

        conectInstance.insertArray("caja_detalle", detalle);

        return new JSONObject().put("monto", monto);

    }

    public static void getByKey(JSONObject obj, SSSessionAbstract session) {
        try {
            String consulta = "select get_by_key('" + COMPONENT + "', '" + obj.getString("key") + "') as json";
            JSONObject data = SPGConect.ejecutarConsultaObject(consulta);
            obj.put("data", data);
            obj.put("estado", "exito");
        } catch (Exception e) {
            obj.put("estado", "error");
            obj.put("error", e.getMessage());
            e.printStackTrace();
        }
    }

    public static JSONObject getByKey(String key) {
        try {
            String consulta = "select get_by_key('" + COMPONENT + "', '" + key + "') as json";
            return SPGConect.ejecutarConsultaObject(consulta);
        } catch (Exception e) {
            e.printStackTrace();
            return null;
        }
    }

    public static JSONObject getByKeyCompraVenta(String key_compra_venta) {
        try {
            String consulta = "select get_by('" + COMPONENT + "', 'key_compra_venta', '" + key_compra_venta
                    + "') as json";
            return SPGConect.ejecutarConsultaObject(consulta);
        } catch (Exception e) {
            e.printStackTrace();
            return null;
        }
    }

    public static JSONObject getByKeyPuntoVenta(String key_punto_venta) {
        try {
            String consulta = "select get_abiertas_punto_venta('" + key_punto_venta + "') as json";
            return SPGConect.ejecutarConsultaObject(consulta);
        } catch (Exception e) {
            e.printStackTrace();
            return null;
        }
    }

    public static void registro(JSONObject obj, SSSessionAbstract session) {
        ConectInstance conectInstance = null;
        try {

            conectInstance = new ConectInstance();
            conectInstance.Transacction();

            JSONObject data = obj.getJSONObject("data");

            if (data.has("key")) {
                data.put("key", data.getString("key"));
            } else {
                data.put("key", SUtil.uuid());
            }
            data.put("estado", 1);
            data.put("fecha_on", SUtil.now());
            data.put("key_usuario", obj.getString("key_usuario"));
            if ("gasto".equals(data.optString("tipo"))) {
                Contabilidad.prepararGasto(obj, conectInstance);
            }
            if ("ingreso".equals(data.optString("tipo"))) {
                Ingreso.preparar(obj);
            }
            JSONObject newData = new JSONObject(data.toString());
            newData.remove("__caja");
            newData.remove("__cuenta_tipo_pago");

            conectInstance.insertArray(COMPONENT, new JSONArray().put(newData));
            switch (data.getString("tipo")) {
                case "gasto":
                    Contabilidad.gasto(obj, conectInstance);
                    break;
                case "ingreso":
                    Ingreso.asentar(obj, conectInstance);
                    break;
                case "ingreso_efectivo":
                    Contabilidad.ingreso_efectivo(obj);
                    break;
                // case "amortizacion": Contabilidad.amortizacion(obj); break;
                case "ingreso_banco":
                    Contabilidad.ingreso_banco(obj, conectInstance);
                    break;
                case "egreso_banco":
                    // obj.getJSONObject("data").put("monto",
                    // obj.getJSONObject("dat|a").getDouble("monto")*-1);
                    Contabilidad.egreso_banco(obj, conectInstance);
                    // obj.getJSONObject("data").put("monto",
                    // obj.getJSONObject("data").getDouble("monto")*-1);
                    break;
                case "egreso_efectivo":
                    obj.getJSONObject("data").put("monto", obj.getJSONObject("data").getDouble("monto") * -1);
                    Contabilidad.egreso_efectivo(obj, conectInstance);
                    obj.getJSONObject("data").put("monto", obj.getJSONObject("data").getDouble("monto") * -1);
                    break;

                case "pago_servicio":
                    obj.getJSONObject("data").put("monto", obj.getJSONObject("data").getDouble("monto") * -1);
                    Contabilidad.pago_servicio(obj);
                    obj.getJSONObject("data").put("monto", obj.getJSONObject("data").getDouble("monto") * -1);
                    break;
                default:
                    break;
            }
            conectInstance.commit();
            obj.put("data", data);
            obj.put("estado", "exito");
        } catch (Exception e) {
            conectInstance.rollback();
            obj.put("estado", "error");
            obj.put("error", e.getMessage());
            e.printStackTrace();
        }
    }

    public static void editar(JSONObject obj, SSSessionAbstract session) {
        try {
            JSONObject data = obj.getJSONObject("data");
            SPGConect.editObject(COMPONENT, data);

            obj.put("data", data);
            obj.put("estado", "exito");

        } catch (Exception e) {
            obj.put("estado", "error");
            obj.put("error", e.getMessage());
            e.printStackTrace();
        }
    }

}
