package Contabilidad;

import org.json.JSONArray;
import org.json.JSONObject;
import Component.Caja;
import Servisofts.SPGConect;
import Servisofts.SUtil;
import Servisofts.SocketCliente.SocketCliente;
import Util.ConectInstance;

public class Contabilidad {

    public static JSONObject getMoneda(String key_empresa, String key_moneda) {
        JSONObject send = new JSONObject();
        send.put("service", "empresa");
        send.put("component", "empresa_moneda");
        send.put("type", "getAll");
        send.put("key_empresa", key_empresa);
        JSONObject resp = SocketCliente.sendSinc("empresa", send);
        resp = resp.getJSONObject("data");

        for (String key : resp.keySet()) {
            JSONObject item = resp.getJSONObject(key);
            if (item.getString("key").equals(key_moneda)) {
                return item;
            }
        }
        return resp;
    }

    public static JSONObject getMonedaBase(String key_empresa) {
        JSONObject send = new JSONObject();
        send.put("service", "empresa");
        send.put("component", "empresa_moneda");
        send.put("type", "getAll");
        send.put("key_empresa", key_empresa);
        JSONObject resp = SocketCliente.sendSinc("empresa", send);
        resp = resp.getJSONObject("data");

        for (String key : resp.keySet()) {
            JSONObject item = resp.getJSONObject(key);
            if (item.getString("tipo").equals("base")) {
                return item;
            }
        }
        return resp;
    }

    public static JSONObject getAjusteEmpresa(String key_empresa, String key_ajuste) {
        JSONObject send = new JSONObject();
        send.put("component", "ajuste_empresa");
        send.put("type", "getByKeyAjuste");
        send.put("key_empresa", key_empresa);
        send.put("key_ajuste", key_ajuste);
        JSONObject resp = SocketCliente.sendSinc("contabilidad", send);
        return resp.getJSONObject("data");
    }

    public static JSONObject getTipoPago(String key_tipo_pago) {
        JSONObject send = new JSONObject();
        send.put("component", "tipo_pago");
        send.put("type", "getByKey");
        send.put("key", key_tipo_pago);
        JSONObject resp = SocketCliente.sendSinc("empresa", send);
        return resp.getJSONObject("data");
    }



    public static JSONObject puntoVentaTipoPago(String key_punto_venta, String key_tipo_pago) {
        JSONObject send = new JSONObject();
        send.put("component", "punto_venta_tipo_pago");
        send.put("type", "getAll");
        send.put("key_punto_venta", key_punto_venta);
        JSONObject resp = SocketCliente.sendSinc("empresa", send);
        resp = resp.getJSONObject("data");

        for (String key : resp.keySet()) {
            JSONObject item = resp.getJSONObject(key);
            if (item.getString("key_tipo_pago").equals(key_tipo_pago)) {
                return item;
            }
        }
        return resp;
    }

    public static JSONObject puntoVentaTipoPago(String key_punto_venta, String key_tipo_pago, String key_moneda) {
        JSONObject send = new JSONObject();
        send.put("component", "punto_venta_tipo_pago");
        send.put("type", "getAll");
        send.put("key_punto_venta", key_punto_venta);
        JSONObject resp = SocketCliente.sendSinc("empresa", send);
        resp = resp.getJSONObject("data");

        for (String key : resp.keySet()) {
            JSONObject item = resp.getJSONObject(key);
            if (item.getString("key_tipo_pago").equals(key_tipo_pago)
                    && item.getString("key_moneda").equals(key_moneda)) {
                return item;
            }
        }
        return resp;
    }

    public static void ingreso(JSONObject obj, ConectInstance conectInstance) throws Exception {
        if (obj.getJSONObject("data").getDouble("monto") <= 0)
            throw new Exception("El monto no puede ser menor o igual a 0");

        JSONObject caja_detalle = obj.getJSONObject("data");

        if (caja_detalle.has("key_comprobante") && !caja_detalle.isNull("key_comprobante")) {
            obj.put("estado", "error");
            obj.put("error", "El asiento ya fue generado anteriormente con el codigo: "
                    + caja_detalle.getString("codigo_comprobante"));
            return;
        }

        JSONObject caja = Caja.getByKey(caja_detalle.getString("key_caja"));

        JSONObject send = new JSONObject();

        JSONObject comprobante = new JSONObject();
        comprobante.put("tipo", "ingreso");
        comprobante.put("fecha", obj.getJSONObject("data").getString("fecha"));
        comprobante.put("descripcion",
                "Caja ingreso de efectivo: " + obj.getJSONObject("data").getString("descripcion"));
        comprobante.put("observacion", obj.getJSONObject("data").getString("descripcion"));

        JSONArray detalle = new JSONArray();

        JSONObject det = new JSONObject();

        // Sale de la cuenta que me pasa el frontend por el haber
        det = new JSONObject();
        det.put("key_cuenta_contable", obj.getJSONObject("data").getString("key_cuenta_contable"));
        det.put("glosa", obj.getJSONObject("data").getString("descripcion"));
        det.put("haber", obj.getJSONObject("data").getDouble("monto"));
        detalle.put(det);

        String keyTipoPago = obj.getJSONObject("data").getString("key_tipo_pago");

        JSONObject tipoPago = Contabilidad.getTipoPago(keyTipoPago);
        JSONObject puntoVentaTipoPago = Contabilidad.puntoVentaTipoPago(caja.getString("key_punto_venta"), keyTipoPago);

        if (tipoPago.optBoolean("pasa_por_caja")) {
            // Entra a caja por el debe
            det = new JSONObject();
            det.put("key_cuenta_contable", caja.getString("key_cuenta_contable"));
            det.put("glosa", obj.getJSONObject("data").getString("descripcion"));
            det.put("debe", obj.getJSONObject("data").getDouble("monto"));
            detalle.put(det);
        } else {
            // Entra a bancos por el debe
            det = new JSONObject();
            det.put("key_cuenta_contable", puntoVentaTipoPago.getString("key_cuenta_contable"));
            det.put("glosa", obj.getJSONObject("data").getString("descripcion"));
            det.put("debe", obj.getJSONObject("data").getDouble("monto"));
            detalle.put(det);
        }

        comprobante.put("detalle", detalle);

        send.put("data", comprobante);
        send.put("component", "asiento_contable");
        send.put("type", "set");
        send.put("key_usuario", "");
        send.put("key_empresa", obj.getString("key_empresa"));
        JSONObject data = SocketCliente.sendSinc("contabilidad", send);

        if (data.getString("estado").equals("error")) {
            throw new Exception(data.getString("error"));
        }

        JSONObject caja_detalle_ = new JSONObject();
        caja_detalle_.put("key", caja_detalle.getString("key"));
        caja_detalle_.put("codigo_comprobante", data.getJSONObject("data").getString("codigo"));
        caja_detalle_.put("key_comprobante", data.getJSONObject("data").getString("key"));
        caja_detalle.put("codigo_comprobante", data.getJSONObject("data").getString("codigo"));
        caja_detalle.put("key_comprobante", data.getJSONObject("data").getString("key"));

        conectInstance.editObject("caja_detalle", caja_detalle_);

    }

    public static void caja_cierre(JSONObject obj) throws Exception {

        obj.getJSONObject("data").put("monto_cierre", 0);
        obj.getJSONObject("data").put("fecha_cierre", SUtil.now());

        SPGConect.editObject("caja", obj.getJSONObject("data"));
        // JSONObject send = new JSONObject();
        // send.put("component", "asiento_contable");
        // send.put("type", "set");
        // send.put("key_usuario", "");
        // send.put("key_empresa", obj.getString("key_empresa"));
        //
        // obj.getJSONObject("data").put("fecha_cierre", SUtil.now());
        //
        // JSONObject comprobante = new JSONObject();
        // comprobante.put("tipo", "traspaso");
        // comprobante.put("fecha", obj.getJSONObject("data").getString("fecha"));
        //
        // if(obj.getJSONObject("data").has("descripcion")){
        // comprobante.put("descripcion", "Cierre de
        // caja"+obj.getJSONObject("data").getString("descripcion"));
        // }else{
        // comprobante.put("descripcion", "Cierre de caja");
        // }
        //
        // comprobante.put("observacion", "Cierre de caja");

        // JSONArray detalle = new JSONArray();

        // JSONArray puntoVentaTipoPagoMontos =
        // Caja.getMontoCajaTipoPago(obj.getJSONObject("data").getString("key"));
        // JSONObject puntoVentaTipoPagos
        // =Contabilidad.puntoVentaTipoPago(obj.getJSONObject("data").getString("key_punto_venta"),null);
        // JSONObject puntoVentaTipoPagos = obj.getJSONObject("punto_venta_tipo_pago");
        // JSONObject puntoVentaTipoPago;

        // cuenta contable caja
        // String keyCuentaContableCaja =
        // obj.getJSONObject("data").getString("key_cuenta_contable");

        // String keyCuentaContableBanco;
        // double monto;
        // double monto_cierre = 0;
        // for (int i = 0; i < JSONObject.getNames(puntoVentaTipoPagos).length; i++) {
        // puntoVentaTipoPago =
        // puntoVentaTipoPagos.getJSONObject(JSONObject.getNames(puntoVentaTipoPagos)[i]);
        // String keyTipoPago=puntoVentaTipoPago.getString("key_tipo_pago");
        //
        // JSONObject tipoPago = Contabilidad.getTipoPago(keyTipoPago);
        // if(tipoPago.optBoolean("pasa_por_caja")){
        // // manda a bancos
        // if(puntoVentaTipoPago.has("key_cuenta_contable")){
        // //keyCuentaContableBanco =
        // puntoVentaTipoPago.getString("key_cuenta_contable");
        // if(puntoVentaTipoPagoMontos.length() > 0){
        // for (int j = 0; j < puntoVentaTipoPagoMontos.length(); j++) {
        // if(puntoVentaTipoPagoMontos.getJSONObject(j).getString("key_tipo_pago").equals(puntoVentaTipoPago.getString("key_tipo_pago"))){
        // monto = puntoVentaTipoPagoMontos.getJSONObject(j).getDouble("monto");
        // monto_cierre+=monto;
        // break;
        // }
        // }
        // }
        //
        // //JSONObject det = new JSONObject();
        // //det.put("key_cuenta_contable", keyCuentaContableBanco);
        // //det.put("glosa", "Cierre de caja
        // "+puntoVentaTipoPago.getString("key_tipo_pago"));
        // //det.put("debe", monto);
        // //detalle.put(det);
        //
        //
        // // Sale de la cuenta que me pasa el frontend por el haber
        // //det = new JSONObject();
        // //det.put("key_cuenta_contable", keyCuentaContableCaja);
        // //det.put("glosa", "Cierre de caja
        // "+puntoVentaTipoPago.getString("key_tipo_pago"));
        // //det.put("haber", monto);
        // //detalle.put(det);
        //
        // }
        //
        // }
        // }

        // comprobante.put("detalle", detalle);
        // send.put("data", comprobante);
        // JSONObject data = SocketCliente.sendSinc("contabilidad", send);

        // if(data.getString("estado").equals("error")){
        // obj.put("estado", "error");
        // obj.put("error", data.getString("error"));
        // return;
        // }

        // monto_cierre=Math.round(monto_cierre * 100.0) / 100.0;
        //
        // if(monto_cierre<0){
        // throw new Exception("Su caja esta en negativo");
        // }

        // obj.getJSONObject("data").put("key_comprobante_cierre",
        // data.getJSONObject("data").getString("key"));
        // obj.getJSONObject("data").put("monto_cierre", 0);
        // obj.getJSONObject("data").put("fecha_cierre", SUtil.now());
        //
        // SPGConect.editObject("caja", obj.getJSONObject("data"));

    }

    public static void ingreso_banco(JSONObject obj, ConectInstance conectInstance) throws Exception {

        if (obj.getJSONObject("data").getDouble("monto") <= 0)
            throw new Exception("El monto no puede ser menor o igual a 0");

        JSONObject caja_detalle = obj.getJSONObject("data");

        if (caja_detalle.has("key_comprobante") && !caja_detalle.isNull("key_comprobante")) {
            obj.put("estado", "error");
            obj.put("error", "El asiento ya fue generado anteriormente con el codigo: "
                    + caja_detalle.getString("codigo_comprobante"));
            return;
        }

        JSONObject caja = Caja.getByKey(caja_detalle.getString("key_caja"));

        String keyMoneda = obj.getJSONObject("data").isNull("key_moneda") ? null : obj.getJSONObject("data").optString("key_moneda", null);

        JSONObject moneda;
        if (keyMoneda == null || keyMoneda.isEmpty()) {
            moneda = Contabilidad.getMonedaBase(caja.getString("key_empresa"));
            keyMoneda = moneda.getString("key");
        } else {
            moneda = Contabilidad.getMoneda(caja.getString("key_empresa"), keyMoneda);
        }

        JSONObject send = new JSONObject();
        send.put("component", "asiento_contable");
        send.put("type", "set");
        send.put("key_usuario", obj.getString("key_usuario"));
        send.put("key_empresa", obj.getString("key_empresa"));

        JSONObject comprobante = new JSONObject();
        comprobante.put("tipo", "ingreso");
        comprobante.put("fecha", caja_detalle.getString("fecha"));
        comprobante.put("descripcion", "Caja ingreso de bancos: " + caja_detalle.getString("descripcion"));
        comprobante.put("observacion", caja_detalle.getString("descripcion"));

        double tipo_cambio = moneda.optDouble("tipo_cambio", 1);
        double monto_me = caja_detalle.getDouble("monto");
        double monto = monto_me * tipo_cambio;

        JSONArray detalle = new JSONArray();

        JSONObject det = new JSONObject();
        det.put("key_cuenta_contable", caja.getString("key_cuenta_contable"));
        det.put("glosa", "Caja ingreso de bancos");
        det.put("debe", monto);
        detalle.put(det);

        det = new JSONObject();
        det.put("key_cuenta_contable", caja_detalle.getString("key_cuenta_banco"));
        det.put("glosa", caja_detalle.getString("descripcion"));
        det.put("haber", monto);
        detalle.put(det);

        comprobante.put("detalle", detalle);
        send.put("data", comprobante);
        JSONObject data = SocketCliente.sendSinc("contabilidad", send);

        JSONObject caja_detalle_ = new JSONObject();
        caja_detalle_.put("key", caja_detalle.getString("key"));
        caja_detalle_.put("codigo_comprobante", data.getJSONObject("data").getString("codigo"));
        caja_detalle_.put("key_comprobante", data.getJSONObject("data").getString("key"));
        caja_detalle_.put("key_moneda", keyMoneda);
        caja_detalle_.put("tipo_cambio", tipo_cambio);

        caja_detalle.put("codigo_comprobante", data.getJSONObject("data").getString("codigo"));
        caja_detalle.put("key_comprobante", data.getJSONObject("data").getString("key"));
        conectInstance.editObject("caja_detalle", caja_detalle_);

    }

    public static void egreso_banco(JSONObject obj, ConectInstance conectInstance) throws Exception {
        if (obj.getJSONObject("data").getDouble("monto") <= 0)
            throw new Exception("El monto no puede ser menor o igual a 0");

        JSONObject caja_detalle = obj.getJSONObject("data");

        if (caja_detalle.has("key_comprobante") && !caja_detalle.isNull("key_comprobante")) {
            obj.put("estado", "error");
            obj.put("error", "El asiento ya fue generado anteriormente con el codigo: "
                    + caja_detalle.getString("codigo_comprobante"));
            return;
        }

        JSONObject caja = Caja.getByKey(caja_detalle.getString("key_caja"));
        JSONObject tipoPago = Contabilidad.getTipoPago(caja_detalle.getString("key_tipo_pago"));
        String keyMoneda=obj.getJSONObject("data").optString("key_moneda", null);

        JSONObject moneda;
        if(keyMoneda == null){
            moneda = Contabilidad.getMonedaBase(caja.getString("key_empresa"));
            keyMoneda = moneda.getString("key");
        }else{
            moneda = Contabilidad.getMoneda(caja.getString("key_empresa"), keyMoneda);
        }


        if(!tipoPago.optBoolean("pasa_por_caja", false)){
            throw new Exception("El tipo de pago no pasa por caja");
        }


        //System.out.println(moneda);

        if(!tipoPago.optBoolean("pasa_por_caja", false)){
            throw new Exception("El tipo de pago no pasa por caja");
        }

        JSONArray cajaTipoPago = Caja.getMontoCajaTipoPago(caja_detalle.getString("key_caja"));

        double monto = 0;
        for (int i = 0; i < cajaTipoPago.length(); i++) {
            JSONObject item = cajaTipoPago.getJSONObject(i);
            if (item.getString("key_tipo_pago").equals(caja_detalle.getString("key_tipo_pago"))) {
                monto = item.optDouble("monto");
                break;
            }
        }

        double montoFrontend = obj.getJSONObject("data").getDouble("monto");
        montoFrontend = Math.round(montoFrontend * 100.0) / 100.0;
        monto = Math.round(monto * 100.0) / 100.0;

        if (monto < montoFrontend) {
            throw new Exception("No tiene suficiente monto para enviar");
        }


        JSONObject puntoVentaTipoPago = Contabilidad.puntoVentaTipoPago(caja.getString("key_punto_venta"), caja_detalle.getString("key_tipo_pago"), keyMoneda);

        JSONObject send = new JSONObject();
        send.put("component", "asiento_contable");
        send.put("type", "set");
        send.put("key_usuario", "");
        send.put("key_empresa", obj.getString("key_empresa"));

        JSONObject comprobante = new JSONObject();
        comprobante.put("tipo", "traspaso");// Cambiar
        comprobante.put("fecha", obj.getJSONObject("data").getString("fecha"));
        comprobante.put("descripcion", "Caja egreso de bancos: " + obj.getJSONObject("data").getString("descripcion"));
        comprobante.put("observacion", obj.getJSONObject("data").getString("descripcion"));

        JSONArray detalle = new JSONArray();

        JSONObject det = new JSONObject();
        det.put("key_cuenta_contable", caja.getString("key_cuenta_contable"));
        det.put("glosa", obj.getJSONObject("data").getString("descripcion"));
        det.put("haber", obj.getJSONObject("data").getDouble("monto"));
        det.put("tags", 
            new JSONObject()
            .put("key_usuario", obj.getString("key_usuario"))
            .put("key_punto_venta", caja.getString("key_punto_venta"))
            .put("key_caja", caja.getString("key"))
            .put("key_sucursal", caja.getString("key_sucursal"))
        );
        detalle.put(det);

        det = new JSONObject();
        det.put("key_cuenta_contable", puntoVentaTipoPago.getString("key_cuenta_contable"));
        det.put("glosa", obj.getJSONObject("data").getString("descripcion"));
        det.put("debe", obj.getJSONObject("data").getDouble("monto"));
        det.put("tags", 
            new JSONObject()
            .put("key_usuario", obj.getString("key_usuario"))
            .put("key_punto_venta", caja.getString("key_punto_venta"))
            .put("key_caja", caja.getString("key"))
            .put("key_sucursal", caja.getString("key_sucursal"))
        );
        detalle.put(det);

        comprobante.put("detalle", detalle);
        send.put("data", comprobante);
        JSONObject data = SocketCliente.sendSinc("contabilidad", send);

        JSONObject caja_detalle_ = new JSONObject();
        caja_detalle_.put("key", caja_detalle.getString("key"));
        caja_detalle_.put("codigo_comprobante", data.getJSONObject("data").getString("codigo"));
        caja_detalle_.put("key_comprobante", data.getJSONObject("data").getString("key"));

        caja_detalle.put("codigo_comprobante", data.getJSONObject("data").getString("codigo"));
        caja_detalle.put("key_comprobante", data.getJSONObject("data").getString("key"));
        conectInstance.editObject("caja_detalle", caja_detalle_);

    }

    public static void ingreso_efectivo(JSONObject obj) throws Exception {

        if (obj.getJSONObject("data").getDouble("monto") <= 0)
            throw new Exception("El monto no puede ser menor o igual a 0");

        JSONObject caja_detalle = obj.getJSONObject("data");

        if (caja_detalle.has("key_comprobante") && !caja_detalle.isNull("key_comprobante")) {
            obj.put("estado", "error");
            obj.put("error", "El asiento ya fue generado anteriormente con el codigo: "
                    + caja_detalle.getString("codigo_comprobante"));
            return;
        }

        JSONObject caja = Caja.getByKey(caja_detalle.getString("key_caja"));

        JSONObject send = new JSONObject();
        send.put("component", "asiento_contable");
        send.put("type", "set");
        send.put("key_usuario", "");
        send.put("key_empresa", obj.getString("key_empresa"));

        JSONObject comprobante = new JSONObject();
        comprobante.put("tipo", "ingreso");
        comprobante.put("fecha", obj.getJSONObject("data").getString("fecha"));
        comprobante.put("descripcion",
                "Caja ingreso de efectivo: " + obj.getJSONObject("data").getString("descripcion"));
        comprobante.put("observacion", obj.getJSONObject("data").getString("descripcion"));

        JSONArray detalle = new JSONArray();

        JSONObject det = new JSONObject();
        det.put("key_cuenta_contable", caja.getString("key_cuenta_contable"));
        det.put("glosa", obj.getJSONObject("data").getString("descripcion"));
        det.put("debe", obj.getJSONObject("data").getDouble("monto"));
        detalle.put(det);

        det = new JSONObject();
        det.put("key_cuenta_contable", obj.getJSONObject("data").getString("key_cuenta_contable"));
        det.put("glosa", obj.getJSONObject("data").getString("descripcion"));
        det.put("haber", obj.getJSONObject("data").getDouble("monto"));
        detalle.put(det);

        comprobante.put("detalle", detalle);
        send.put("data", comprobante);
        JSONObject data = SocketCliente.sendSinc("contabilidad", send);

        JSONObject caja_detalle_ = new JSONObject();
        caja_detalle_.put("key", caja_detalle.getString("key"));
        caja_detalle_.put("codigo_comprobante", data.getJSONObject("data").getString("codigo"));
        caja_detalle_.put("key_comprobante", data.getJSONObject("data").getString("key"));

        caja_detalle.put("codigo_comprobante", data.getJSONObject("data").getString("codigo"));
        caja_detalle.put("key_comprobante", data.getJSONObject("data").getString("key"));
        SPGConect.editObject("caja_detalle", caja_detalle_);

    }

    public static void egreso_efectivo(JSONObject obj, ConectInstance conectInstance) throws Exception {

        if (obj.getJSONObject("data").getDouble("monto") <= 0)
            throw new Exception("El monto no puede ser menor o igual a 0");

        JSONObject caja_detalle = obj.getJSONObject("data");

        if (caja_detalle.has("key_comprobante") && !caja_detalle.isNull("key_comprobante")) {
            obj.put("estado", "error");
            obj.put("error", "El asiento ya fue generado anteriormente con el codigo: "
                    + caja_detalle.getString("codigo_comprobante"));
            return;
        }

        JSONObject caja = Caja.getByKey(caja_detalle.getString("key_caja"));

        JSONObject send = new JSONObject();
        send.put("component", "asiento_contable");
        send.put("type", "set");
        send.put("key_usuario", "");
        send.put("key_empresa", obj.getString("key_empresa"));

        JSONObject comprobante = new JSONObject();
        comprobante.put("tipo", "egreso");
        comprobante.put("fecha", obj.getJSONObject("data").getString("fecha"));
        comprobante.put("descripcion",
                "Caja egreso de efectivo: " + obj.getJSONObject("data").getString("descripcion"));
        comprobante.put("observacion", obj.getJSONObject("data").getString("descripcion"));

        JSONArray detalle = new JSONArray();

        JSONObject det = new JSONObject();
        det.put("key_cuenta_contable", caja.getString("key_cuenta_contable"));
        det.put("glosa", obj.getJSONObject("data").getString("descripcion"));
        det.put("haber", obj.getJSONObject("data").getDouble("monto"));
        detalle.put(det);

        det = new JSONObject();
        det.put("key_cuenta_contable", obj.getJSONObject("data").getString("key_cuenta_contable"));
        det.put("glosa", obj.getJSONObject("data").getString("descripcion"));
        det.put("debe", obj.getJSONObject("data").getDouble("monto"));
        detalle.put(det);

        comprobante.put("detalle", detalle);
        send.put("data", comprobante);
        JSONObject data = SocketCliente.sendSinc("contabilidad", send);

        JSONObject caja_detalle_ = new JSONObject();
        caja_detalle_.put("key", caja_detalle.getString("key"));
        caja_detalle_.put("codigo_comprobante", data.getJSONObject("data").getString("codigo"));
        caja_detalle_.put("key_comprobante", data.getJSONObject("data").getString("key"));

        caja_detalle.put("codigo_comprobante", data.getJSONObject("data").getString("codigo"));
        caja_detalle.put("key_comprobante", data.getJSONObject("data").getString("key"));
        conectInstance.editObject("caja_detalle", caja_detalle_);

    }

    public static void pago_servicio(JSONObject obj) throws Exception {
        if (obj.getJSONObject("data").getDouble("monto") <= 0)
            throw new Exception("El monto no puede ser menor o igual a 0");

        JSONObject caja_detalle = obj.getJSONObject("data");

        if (caja_detalle.has("key_comprobante") && !caja_detalle.isNull("key_comprobante")) {
            obj.put("estado", "error");
            obj.put("error", "El asiento ya fue generado anteriormente con el codigo: "
                    + caja_detalle.getString("codigo_comprobante"));
            return;
        }

        JSONObject caja = Caja.getByKey(caja_detalle.getString("key_caja"));

        JSONObject send = new JSONObject();
        send.put("component", "asiento_contable");
        send.put("type", "set");
        send.put("key_usuario", "");
        send.put("key_empresa", obj.getString("key_empresa"));

        JSONObject comprobante = new JSONObject();
        comprobante.put("tipo", "egreso");
        comprobante.put("fecha", obj.getJSONObject("data").getString("fecha"));
        comprobante.put("descripcion", "Caja pago de servicio: " + obj.getJSONObject("data").getString("descripcion"));
        comprobante.put("observacion", obj.getJSONObject("data").getString("descripcion"));

        JSONArray detalle = new JSONArray();

        JSONObject det = new JSONObject();
        det.put("key_cuenta_contable", caja.getString("key_cuenta_contable"));
        det.put("glosa", obj.getJSONObject("data").getString("descripcion"));
        det.put("haber", obj.getJSONObject("data").getDouble("monto"));
        detalle.put(det);

        JSONObject ajusteEmpresa = Contabilidad.getAjusteEmpresa(obj.getString("key_empresa"), "cuentas_por_pagar");

        det = new JSONObject();
        det.put("codigo", ajusteEmpresa.getString("codigo"));
        det.put("glosa", obj.getJSONObject("data").getString("descripcion"));
        det.put("debe", obj.getJSONObject("data").getDouble("monto"));
        detalle.put(det);

        // esta parte solo cuando se envia la plata a bancos

        // if(!obj.getJSONObject("data").getBoolean("enviar_cierre_caja")){
        // Entra a bancos por el debe
        det = new JSONObject();
        det.put("key_cuenta_contable", obj.getJSONObject("data").getString("key_cuenta_contable_banco"));
        det.put("glosa", obj.getJSONObject("data").getString("descripcion"));
        det.put("debe", obj.getJSONObject("data").getDouble("monto"));
        detalle.put(det);

        // Sale de caja por el haber
        det = new JSONObject();
        det.put("key_cuenta_contable", caja.getString("key_cuenta_contable"));
        det.put("glosa", obj.getJSONObject("data").getString("descripcion"));
        det.put("haber", obj.getJSONObject("data").getDouble("monto"));
        detalle.put(det);
        // }

        comprobante.put("detalle", detalle);
        send.put("data", comprobante);
        JSONObject data = SocketCliente.sendSinc("contabilidad", send);

        if (data.has("estado") && data.getString("estado").equals("error")) {
            throw new Exception(data.getString("error"));
        }

        JSONObject caja_detalle_ = new JSONObject();
        caja_detalle_.put("key", caja_detalle.getString("key"));
        caja_detalle_.put("codigo_comprobante", data.getJSONObject("data").getString("codigo"));
        caja_detalle_.put("key_comprobante", data.getJSONObject("data").getString("key"));

        caja_detalle.put("codigo_comprobante", data.getJSONObject("data").getString("codigo"));
        caja_detalle.put("key_comprobante", data.getJSONObject("data").getString("key"));

        SPGConect.editObject("caja_detalle", caja_detalle_);

    }

    public static void amortizacion(JSONObject obj) throws Exception {
        if (obj.getJSONObject("data").getDouble("monto") <= 0)
            throw new Exception("El monto no puede ser menor o igual a 0");

        JSONObject caja_detalle = obj.getJSONObject("data");

        if (caja_detalle.has("key_comprobante") && !caja_detalle.isNull("key_comprobante")) {
            obj.put("estado", "error");
            obj.put("error", "El asiento ya fue generado anteriormente con el codigo: "
                    + caja_detalle.getString("codigo_comprobante"));
            return;
        }

        JSONObject caja = Caja.getByKey(caja_detalle.getString("key_caja"));

        JSONObject send = new JSONObject();
        send.put("component", "asiento_contable");
        send.put("type", "set");
        send.put("key_usuario", "");
        send.put("key_empresa", obj.getString("key_empresa"));

        JSONObject comprobante = new JSONObject();
        comprobante.put("tipo", "ingreso");
        comprobante.put("fecha", obj.getJSONObject("data").getString("fecha"));
        comprobante.put("descripcion", "Caja cobro de servicio: " + obj.getJSONObject("data").getString("descripcion"));
        comprobante.put("observacion", obj.getJSONObject("data").getString("descripcion"));

        JSONArray detalle = new JSONArray();

        JSONObject det = new JSONObject();

        JSONObject ajusteEmpresa = Contabilidad.getAjusteEmpresa(obj.getString("key_empresa"), "cuentas_por_pagar");
        det = new JSONObject();
        det.put("codigo", ajusteEmpresa.getString("codigo"));
        det.put("glosa", obj.getJSONObject("data").getString("descripcion"));
        det.put("haber", obj.getJSONObject("data").getDouble("monto"));
        detalle.put(det);

        det = new JSONObject();
        det.put("key_cuenta_contable", caja.getString("key_cuenta_contable"));
        det.put("glosa", obj.getJSONObject("data").getString("descripcion"));
        det.put("debe", obj.getJSONObject("data").getDouble("monto"));
        detalle.put(det);

        // esta parte solo cuando se envia la plata a bancos

        if (!obj.getJSONObject("data").getBoolean("enviar_cierre_caja")) {
            // Sale de caja por el haber
            det = new JSONObject();
            det.put("key_cuenta_contable", caja.getString("key_cuenta_contable"));
            det.put("glosa", obj.getJSONObject("data").getString("descripcion"));
            det.put("haber", obj.getJSONObject("data").getDouble("monto"));
            detalle.put(det);

            // Entra a bancos por el debe
            det = new JSONObject();
            det.put("key_cuenta_contable", obj.getJSONObject("data").getString("key_cuenta_contable_banco"));
            det.put("glosa", obj.getJSONObject("data").getString("descripcion"));
            det.put("debe", obj.getJSONObject("data").getDouble("monto"));
            detalle.put(det);
        }

        comprobante.put("detalle", detalle);
        send.put("data", comprobante);
        JSONObject data = SocketCliente.sendSinc("contabilidad", send);

        if (data.has("estado") && data.getString("estado").equals("error")) {
            throw new Exception(data.getString("error"));
        }

        JSONObject caja_detalle_ = new JSONObject();
        caja_detalle_.put("key", caja_detalle.getString("key"));
        caja_detalle_.put("codigo_comprobante", data.getJSONObject("data").getString("codigo"));
        caja_detalle_.put("key_comprobante", data.getJSONObject("data").getString("key"));

        caja_detalle.put("codigo_comprobante", data.getJSONObject("data").getString("codigo"));
        caja_detalle.put("key_comprobante", data.getJSONObject("data").getString("key"));

        SPGConect.editObject("caja_detalle", caja_detalle_);

    }


    // ---------------------------------------------------------------------------------------------
    // Gasto pagado desde la caja (luz, limpieza, refrigerio...). Sale de un tipo de pago del punto de
    // venta (efectivo -> se valida el saldo; banco/QR -> sin validar saldo) y genera el asiento:
    //   Debe  cuenta de gasto (tipo GASTO)            monto - IVA
    //   Debe  IVA credito fiscal (solo con factura)   IVA
    //   Haber cuenta del tipo de pago                 monto
    // prepararGasto valida y completa el caja_detalle ANTES de insertarlo; gasto() arma el asiento DESPUES.
    // ---------------------------------------------------------------------------------------------
    private static String sql(String v) {
        return v == null ? "" : v.replace("'", "''");
    }

    public static void prepararGasto(JSONObject obj, ConectInstance conectInstance) throws Exception {
        JSONObject data = obj.getJSONObject("data");
        JSONObject caja = Caja.getByKey(data.optString("key_caja"));
        if (caja == null || caja.isEmpty())
            throw new Exception("No existe la caja.");
        if (caja.optInt("estado", 0) != 1 || (caja.has("fecha_cierre") && !caja.isNull("fecha_cierre")))
            throw new Exception("La caja esta cerrada.");
        String key_empresa = caja.getString("key_empresa");
        obj.put("key_empresa", key_empresa);

        double monto = Math.abs(data.optDouble("monto", 0));
        monto = Math.round(monto * 100.0) / 100.0;
        if (monto <= 0)
            throw new Exception("El monto del gasto tiene que ser mayor a 0.");
        if (data.optString("descripcion", "").trim().isEmpty())
            throw new Exception("Escriba una descripcion del gasto.");

        // Cuenta de gasto: de la empresa y de tipo GASTO (costos 5.x y gastos 6.x).
        String key_cuenta_gasto = data.optString("key_cuenta_contable", "");
        if (key_cuenta_gasto.isEmpty())
            throw new Exception("Seleccione la cuenta de gasto.");
        JSONObject cuenta = SocketCliente.sendSinc("contabilidad", new JSONObject()
                .put("component", "cuenta_contable").put("type", "getByKey").put("key", key_cuenta_gasto));
        cuenta = cuenta == null ? null : cuenta.optJSONObject("data");
        if (cuenta == null || !key_empresa.equals(cuenta.optString("key_empresa"))
                || !"GASTO".equalsIgnoreCase(cuenta.optString("tipo")) || cuenta.optInt("estado", 0) <= 0)
            throw new Exception("La cuenta seleccionada no es una cuenta de gasto de la empresa.");

        // Tipo de pago: habilitado en el punto de venta de la caja; efectivo o banco (no credito).
        String key_etp = data.optString("key_empresa_tipo_pago", "");
        JSONObject etp = SPGConect.ejecutarConsultaObject("select (select to_json(e.*) from empresa_tipo_pago e "
                + "join empresa_tipo_pago_punto_venta pv on pv.key_empresa_tipo_pago = e.key and pv.estado > 0 "
                + "where e.key = '" + sql(key_etp) + "' and e.estado > 0 and pv.key_punto_venta = '"
                + sql(caja.getString("key_punto_venta")) + "' limit 1) as json");
        if (etp == null || etp.isEmpty())
            throw new Exception("El tipo de pago no esta habilitado en este punto de venta.");
        String key_tipo_pago = etp.optString("key_tipo_pago");
        if (!"caja".equals(key_tipo_pago) && !"banco".equals(key_tipo_pago))
            throw new Exception("Un gasto solo se puede pagar con efectivo o banco.");
        if (etp.optString("key_cuenta_contable", "").isEmpty())
            throw new Exception("El tipo de pago no tiene cuenta contable.");

        // Retención (fase 3b): gasto sin factura con { grupo, modo }. Al retener sale de la caja solo lo que recibe el
        // proveedor. Solo en moneda base.
        JSONObject retencion = data.optJSONObject("retencion");
        JSONObject calcRet = null;
        if (retencion != null && !retencion.optString("grupo", "").isEmpty()) {
            if (data.optBoolean("con_factura", false))
                throw new Exception("La retencion es solo para gastos sin factura.");
            calcRet = calcularImpuestosGasto(key_empresa, monto, false, retencion);
            if (calcRet == null || calcRet.isNull("retencion"))
                throw new Exception("La empresa no tiene retenciones configuradas en Contabilidad -> Impuestos.");
            if (!etp.optString("key_moneda", "").isEmpty()) {
                JSONObject mon = getMoneda(key_empresa, etp.optString("key_moneda"));
                if (mon != null && mon.optDouble("tipo_cambio", 1) != 1)
                    throw new Exception("La retencion solo se puede aplicar a pagos en la moneda base.");
            }
            monto = calcRet.getJSONObject("retencion").getDouble("pago_proveedor");
        }

        if ("caja".equals(key_tipo_pago)) {
            double saldo = 0;
            JSONArray saldos = Caja.getMontoCajaTipoPago(caja.getString("key"));
            for (int i = 0; saldos != null && i < saldos.length(); i++) {
                JSONObject item = saldos.getJSONObject(i);
                if (key_etp.equals(item.optString("key_empresa_tipo_pago")))
                    saldo += item.optDouble("monto", 0);
            }
            saldo = Math.round(saldo * 100.0) / 100.0;
            if (saldo < monto)
                throw new Exception("No hay suficiente efectivo en caja para este gasto (disponible " + saldo + ").");
        }

        double tipo_cambio = 1;
        String key_moneda = etp.optString("key_moneda", "");
        if (!key_moneda.isEmpty()) {
            JSONObject moneda = getMoneda(key_empresa, key_moneda);
            tipo_cambio = moneda == null ? 1 : moneda.optDouble("tipo_cambio", 1);
            data.put("key_moneda", key_moneda);
        }

        boolean con_factura = data.optBoolean("con_factura", false);
        data.put("monto", monto * -1);
        data.put("tipo_cambio", tipo_cambio);
        data.put("key_tipo_pago", key_tipo_pago);
        data.put("key_empresa_tipo_pago", key_etp);
        if (!data.has("fecha") || data.isNull("fecha") || data.optString("fecha").isEmpty())
            data.put("fecha", caja.getString("fecha"));
        // Datos del gasto guardados en el movimiento (columna json "data").
        data.put("data", new JSONObject()
                .put("key_cuenta_contable", key_cuenta_gasto)
                .put("cuenta", cuenta.optString("codigo") + " " + cuenta.optString("descripcion"))
                .put("con_factura", con_factura)
                .put("nit", data.optString("nit", ""))
                .put("nro_factura", data.optString("nro_factura", "")));
        // Centro de costo (unidad de negocio) del gasto: contabilidad guarda el reparto 100 % y lo valida (empresa).
        String key_centro_costo = data.optString("key_centro_costo", "");
        if (!key_centro_costo.isEmpty() && !"null".equals(key_centro_costo))
            data.getJSONObject("data").put("key_centro_costo", key_centro_costo);
        data.remove("key_centro_costo");
        if (calcRet != null)
            data.getJSONObject("data").put("retencion", calcRet.getJSONObject("retencion"));
        data.remove("retencion");
        data.put("__cuenta_tipo_pago", etp.getString("key_cuenta_contable"));
        data.put("__caja", caja);
    }

    // Impuestos de un gasto con factura según el catálogo de contabilidad (impuesto/calcular). null si la empresa no
    // tiene catálogo: se usa el IVA de enviroment y el ajuste credito_iva como antes.
    static JSONObject calcularImpuestosGasto(String key_empresa, double monto) throws Exception {
        return calcularImpuestosGasto(key_empresa, monto, true, null);
    }

    // retencion: { grupo, modo: retener | asumir } (fase 3b, solo sin factura) o null.
    static JSONObject calcularImpuestosGasto(String key_empresa, double monto, boolean facturar, JSONObject retencion)
            throws Exception {
        JSONObject datos = new JSONObject().put("aplica", "compra").put("facturar", facturar)
                .put("detalle", new JSONArray().put(new JSONObject().put("key", "0").put("total", monto)));
        if (retencion != null)
            datos.put("retencion", retencion);
        JSONObject resp = SocketCliente.sendSinc("contabilidad", new JSONObject()
                .put("component", "impuesto").put("type", "calcular").put("key_empresa", key_empresa)
                .put("data", datos));
        if (resp == null || !"exito".equals(resp.optString("estado")))
            throw new Exception(resp == null ? "Contabilidad no respondió al calcular los impuestos del gasto."
                    : resp.optString("error", "Error al calcular los impuestos del gasto."));
        JSONObject calc = resp.getJSONObject("data");
        return calc.optBoolean("activo", false) ? calc : null;
    }

    /** tags de las líneas de gasto: con key_centro_costo si el gasto lo tiene (copia; tags se comparte). */
    private static JSONObject tagsGasto(JSONObject tags, JSONObject extra) {
        String k = extra == null ? "" : extra.optString("key_centro_costo", "");
        return k.isEmpty() ? tags : new JSONObject(tags.toString()).put("key_centro_costo", k);
    }

    public static void gasto(JSONObject obj, ConectInstance conectInstance) throws Exception {
        JSONObject data = obj.getJSONObject("data");
        JSONObject caja = data.getJSONObject("__caja");
        String key_empresa = obj.getString("key_empresa");
        JSONObject extra = data.getJSONObject("data");

        double monto_me = Math.abs(data.getDouble("monto"));
        double monto = Math.round(monto_me * data.optDouble("tipo_cambio", 1) * 100.0) / 100.0;

        double iva = 0;
        String key_cuenta_iva = "";
        JSONObject calc = extra.optBoolean("con_factura", false) ? calcularImpuestosGasto(key_empresa, monto) : null;
        if (calc != null) {
            // Empresa con catálogo de impuestos (developers/modulos/impuestos-plan.md): IVA y cuenta del catálogo.
            JSONArray totales = calc.getJSONArray("totales");
            for (int i = 0; i < totales.length(); i++) {
                JSONObject t = totales.getJSONObject(i);
                double m = t.getDouble("monto");
                if (m <= 0 || t.optString("calculo").equals("excluido"))
                    continue;
                if (!key_cuenta_iva.isEmpty() && !key_cuenta_iva.equals(t.getString("key_cuenta_contable")))
                    throw new Exception("El gasto tiene impuestos con cuentas distintas; regístrelo como comprobante manual.");
                key_cuenta_iva = t.getString("key_cuenta_contable");
                iva += m;
            }
            iva = Math.round(iva * 100.0) / 100.0;
        } else if (extra.optBoolean("con_factura", false)) {
            JSONObject env = SocketCliente.sendSinc("contabilidad", new JSONObject()
                    .put("component", "enviroment").put("type", "getEnviroment")
                    .put("key_empresa", key_empresa).put("enviroment", "IVA"));
            double porc_iva = env == null || env.optJSONObject("data") == null ? 0
                    : env.getJSONObject("data").optDouble("observacion", 0);
            JSONObject ajuste = getAjusteEmpresa(key_empresa, "credito_iva");
            // getByKeyAjuste devuelve la cuenta contable configurada (su "key" es la cuenta).
            key_cuenta_iva = ajuste == null ? "" : ajuste.optString("key_cuenta_contable", ajuste.optString("key", ""));
            if (porc_iva <= 0 || key_cuenta_iva.isEmpty())
                throw new Exception("Para gastos con factura falta configurar el IVA o la cuenta 'IVA Credito Fiscal' de la empresa.");
            iva = Math.round(monto * porc_iva / 100.0 * 100.0) / 100.0;
        }

        JSONObject tags = new JSONObject()
                .put("key_usuario", obj.optString("key_usuario"))
                .put("key_punto_venta", caja.optString("key_punto_venta"))
                .put("key_caja", caja.optString("key"))
                .put("key_sucursal", caja.optString("key_sucursal"));
        String glosa = data.getString("descripcion");

        JSONArray detalle = new JSONArray();
        JSONObject ret = extra.optJSONObject("retencion");
        if (ret != null) {
            // Gasto por el monto acordado; cada componente a su cuenta por pagar; si la asume la empresa, su costo a la
            // cuenta de gasto de la retención; del pago sale lo que recibe el proveedor (data.monto ya es ese).
            detalle.put(new JSONObject().put("key_cuenta_contable", extra.getString("key_cuenta_contable"))
                    .put("glosa", glosa).put("debe", ret.getDouble("monto_acordado")).put("tags", tagsGasto(tags, extra)));
            JSONArray lr = ret.getJSONArray("lineas");
            for (int i = 0; i < lr.length(); i++) {
                JSONObject l = lr.getJSONObject(i);
                if (l.getDouble("monto") <= 0)
                    continue;
                String g = "Retencion " + l.optString("descripcion") + " - " + glosa;
                if ("asumir".equals(ret.optString("modo")))
                    detalle.put(new JSONObject().put("key_cuenta_contable", l.getString("key_cuenta_gasto"))
                            .put("glosa", g).put("debe", l.getDouble("monto")).put("tags", tagsGasto(tags, extra)));
                detalle.put(new JSONObject().put("key_cuenta_contable", l.getString("key_cuenta_contable"))
                        .put("glosa", g).put("haber", l.getDouble("monto")).put("tags", tags));
            }
        } else
        detalle.put(new JSONObject().put("key_cuenta_contable", extra.getString("key_cuenta_contable"))
                .put("glosa", glosa).put("debe", Math.round((monto - iva) * 100.0) / 100.0).put("tags", tagsGasto(tags, extra)));
        if (iva > 0)
            detalle.put(new JSONObject().put("key_cuenta_contable", key_cuenta_iva)
                    .put("glosa", "IVA credito fiscal - " + glosa).put("debe", iva).put("tags", tags));
        // Tipo de pago en moneda extranjera: la cuenta lleva su saldo en esa moneda (haber_me); asiento_contable/set
        // guarda lo que recibe, sin calcularlo.
        JSONObject lineaPago = new JSONObject().put("key_cuenta_contable", data.getString("__cuenta_tipo_pago"))
                .put("glosa", glosa).put("haber", monto).put("tags", tags);
        if (data.optDouble("tipo_cambio", 1) != 1)
            lineaPago.put("haber_me", Math.round(monto_me * 100.0) / 100.0);
        detalle.put(lineaPago);

        JSONObject comprobante = new JSONObject()
                .put("tipo", "egreso")
                .put("fecha", data.getString("fecha").substring(0, 10))
                .put("descripcion", "Gasto de caja: " + glosa)
                .put("observacion", glosa)
                .put("detalle", detalle);
        JSONObject resp = SocketCliente.sendSinc("contabilidad", new JSONObject()
                .put("component", "asiento_contable").put("type", "set")
                .put("key_usuario", obj.optString("key_usuario")).put("key_empresa", key_empresa)
                .put("data", comprobante));
        if (resp == null || !"exito".equals(resp.optString("estado")) || resp.optJSONObject("data") == null)
            throw new Exception(resp == null ? "Contabilidad no respondio." : resp.optString("error", "Error al generar el asiento del gasto."));

        JSONObject asiento = resp.getJSONObject("data");
        if (ret != null)
            calc = new JSONObject().put("totales", ret.getJSONArray("lineas"));
        if (calc != null) {
            // Reporte de impuestos (contabilidad asiento_impuesto, fase 3a). No corta el gasto si falla.
            SocketCliente.sendSinc("contabilidad", new JSONObject()
                    .put("component", "asiento_impuesto").put("type", "registro").put("key_empresa", key_empresa)
                    .put("key_asiento_contable", asiento.getString("key")).put("operacion", "gasto")
                    .put("fecha", data.getString("fecha")).put("calc", calc)
                    .put("factura", new JSONObject().put("nit", extra.optString("nit", ""))
                            .put("nro_factura", extra.optString("nro_factura", ""))));
        }
        extra.put("monto_base", monto).put("iva", iva).put("key_cuenta_iva", key_cuenta_iva)
                .put("key_cuenta_tipo_pago", data.getString("__cuenta_tipo_pago"));
        conectInstance.editObject("caja_detalle", new JSONObject()
                .put("key", data.getString("key"))
                .put("key_comprobante", asiento.getString("key"))
                .put("codigo_comprobante", asiento.getString("codigo"))
                .put("data", extra));
        data.put("key_comprobante", asiento.getString("key"));
        data.put("codigo_comprobante", asiento.getString("codigo"));
        data.remove("__caja");
        data.remove("__cuenta_tipo_pago");
    }

    public static void anularGasto(JSONObject obj, ConectInstance conectInstance) throws Exception {
        String key_gasto = obj.optString("key_caja_detalle", "");
        String motivo = obj.optString("motivo", "").trim();
        if (motivo.isEmpty())
            throw new Exception("Escriba el motivo de la anulacion.");
        JSONObject gasto = SPGConect.ejecutarConsultaObject("select (select to_json(cd.*) from caja_detalle cd where cd.key = '"
                + sql(key_gasto) + "' and cd.tipo = 'gasto' and cd.estado > 0) as json");
        if (gasto == null || gasto.isEmpty())
            throw new Exception("No existe el gasto.");
        if (gasto.has("datos_anulacion") && !gasto.isNull("datos_anulacion") && !gasto.optString("datos_anulacion").isEmpty())
            throw new Exception("El gasto ya fue anulado.");
        JSONObject caja = Caja.getByKey(gasto.getString("key_caja"));
        if (caja == null || caja.optInt("estado", 0) != 1 || (caja.has("fecha_cierre") && !caja.isNull("fecha_cierre")))
            throw new Exception("Solo se puede anular un gasto mientras su caja esta abierta.");
        String key_empresa = caja.getString("key_empresa");

        JSONObject extra = gasto.optJSONObject("data");
        if (extra == null) extra = new JSONObject();
        double monto_me = Math.abs(gasto.getDouble("monto"));
        double monto = extra.has("monto_base") ? extra.getDouble("monto_base")
                : Math.round(monto_me * gasto.optDouble("tipo_cambio", 1) * 100.0) / 100.0;
        double iva = extra.optDouble("iva", 0);
        String key_cuenta_iva = extra.optString("key_cuenta_iva", "");
        String key_cuenta_tipo_pago = extra.optString("key_cuenta_tipo_pago", "");
        if (key_cuenta_tipo_pago.isEmpty()) {
            JSONObject etp = SPGConect.ejecutarConsultaObject("select (select to_json(e.*) from empresa_tipo_pago e where e.key = '"
                    + sql(gasto.optString("key_empresa_tipo_pago")) + "') as json");
            key_cuenta_tipo_pago = etp == null ? "" : etp.optString("key_cuenta_contable", "");
        }
        if (extra.optBoolean("con_factura", false) && !extra.has("iva")) {
            // Gastos registrados antes de guardar el IVA: se recalcula con el % actual.
            JSONObject env = SocketCliente.sendSinc("contabilidad", new JSONObject().put("component", "enviroment")
                    .put("type", "getEnviroment").put("key_empresa", key_empresa).put("enviroment", "IVA"));
            double porc = env == null || env.optJSONObject("data") == null ? 0 : env.getJSONObject("data").optDouble("observacion", 0);
            JSONObject ajuste = getAjusteEmpresa(key_empresa, "credito_iva");
            key_cuenta_iva = ajuste == null ? "" : ajuste.optString("key_cuenta_contable", ajuste.optString("key", ""));
            iva = Math.round(monto * porc / 100.0 * 100.0) / 100.0;
        }
        if (key_cuenta_tipo_pago.isEmpty() || extra.optString("key_cuenta_contable", "").isEmpty())
            throw new Exception("No se pueden reconstruir las cuentas del gasto para anularlo.");

        String fecha = caja.getString("fecha");
        String glosa = "Anulacion: " + gasto.optString("descripcion") + " (" + motivo + ")";
        JSONObject tags = new JSONObject().put("key_usuario", obj.optString("key_usuario"))
                .put("key_punto_venta", caja.optString("key_punto_venta")).put("key_caja", caja.optString("key"))
                .put("key_sucursal", caja.optString("key_sucursal"));

        JSONArray detalle = new JSONArray();
        JSONObject lineaPago = new JSONObject().put("key_cuenta_contable", key_cuenta_tipo_pago).put("glosa", glosa).put("debe", monto).put("tags", tags);
        if (gasto.optDouble("tipo_cambio", 1) != 1)
            lineaPago.put("debe_me", Math.round(monto_me * 100.0) / 100.0);
        detalle.put(lineaPago);
        JSONObject ret = extra.optJSONObject("retencion");
        if (ret != null) {
            // Inversa del asiento con retención (ver gasto): gasto por el acordado, retenciones y su gasto si se asumió.
            detalle.put(new JSONObject().put("key_cuenta_contable", extra.getString("key_cuenta_contable")).put("glosa", glosa)
                    .put("haber", ret.getDouble("monto_acordado")).put("tags", tagsGasto(tags, extra)));
            JSONArray lr = ret.getJSONArray("lineas");
            for (int i = 0; i < lr.length(); i++) {
                JSONObject l = lr.getJSONObject(i);
                if (l.getDouble("monto") <= 0)
                    continue;
                if ("asumir".equals(ret.optString("modo")))
                    detalle.put(new JSONObject().put("key_cuenta_contable", l.getString("key_cuenta_gasto")).put("glosa", glosa)
                            .put("haber", l.getDouble("monto")).put("tags", tagsGasto(tags, extra)));
                detalle.put(new JSONObject().put("key_cuenta_contable", l.getString("key_cuenta_contable")).put("glosa", glosa)
                        .put("debe", l.getDouble("monto")).put("tags", tags));
            }
        } else {
        detalle.put(new JSONObject().put("key_cuenta_contable", extra.getString("key_cuenta_contable")).put("glosa", glosa)
                .put("haber", Math.round((monto - iva) * 100.0) / 100.0).put("tags", tagsGasto(tags, extra)));
        if (iva > 0 && !key_cuenta_iva.isEmpty())
            detalle.put(new JSONObject().put("key_cuenta_contable", key_cuenta_iva).put("glosa", glosa).put("haber", iva).put("tags", tags));
        }

        JSONObject resp = SocketCliente.sendSinc("contabilidad", new JSONObject()
                .put("component", "asiento_contable").put("type", "set")
                .put("key_usuario", obj.optString("key_usuario")).put("key_empresa", key_empresa)
                .put("data", new JSONObject().put("tipo", "ingreso").put("fecha", fecha.substring(0, 10))
                        .put("descripcion", "Anulacion de gasto de caja: " + gasto.optString("descripcion"))
                        .put("observacion", glosa).put("detalle", detalle)));
        if (resp == null || !"exito".equals(resp.optString("estado")) || resp.optJSONObject("data") == null)
            throw new Exception(resp == null ? "Contabilidad no respondio." : resp.optString("error", "Error al generar el asiento de anulacion."));
        JSONObject asiento = resp.getJSONObject("data");
        if (!gasto.isNull("key_comprobante") && !gasto.optString("key_comprobante").isEmpty())
            SocketCliente.sendSinc("contabilidad", new JSONObject()
                    .put("component", "asiento_impuesto").put("type", "anular").put("key_empresa", key_empresa)
                    .put("key_asiento_contable", gasto.getString("key_comprobante")));

        String key_anulacion = SUtil.uuid();
        conectInstance.insertArray("caja_detalle", new JSONArray().put(new JSONObject()
                .put("key", key_anulacion).put("estado", 1).put("fecha_on", SUtil.now()).put("fecha", fecha)
                .put("key_usuario", obj.optString("key_usuario")).put("key_caja", caja.getString("key"))
                .put("tipo", "anulacion_gasto").put("descripcion", "Anulacion de gasto: " + gasto.optString("descripcion"))
                .put("monto", monto_me).put("key_moneda", gasto.opt("key_moneda")).put("tipo_cambio", gasto.optDouble("tipo_cambio", 1))
                .put("key_tipo_pago", gasto.opt("key_tipo_pago")).put("key_empresa_tipo_pago", gasto.opt("key_empresa_tipo_pago"))
                .put("key_caja_detalle_original", gasto.getString("key"))
                .put("key_comprobante", asiento.getString("key")).put("codigo_comprobante", asiento.getString("codigo"))));
        conectInstance.editObject("caja_detalle", new JSONObject().put("key", gasto.getString("key"))
                .put("datos_anulacion", new JSONObject().put("motivo", motivo).put("key_usuario", obj.optString("key_usuario"))
                        .put("fecha", SUtil.now()).put("key_caja_detalle_anulacion", key_anulacion)
                        .put("codigo_comprobante", asiento.getString("codigo"))));
        obj.put("data", new JSONObject().put("key_caja_detalle_anulacion", key_anulacion)
                .put("codigo_comprobante", asiento.getString("codigo")));
    }
}
