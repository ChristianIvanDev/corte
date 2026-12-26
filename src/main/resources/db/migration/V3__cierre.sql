CREATE OR REPLACE PACKAGE cierre AS
  -- Abre el día y guarda los saldos iniciales. Si ya estaba abierto con el mismo archivo, no hace nada.
  PROCEDURE abrir(p_fecha DATE, p_huella VARCHAR2, p_pagos PLS_INTEGER, p_centavos NUMBER);
  -- Aplica los siguientes pagos pendientes, en el orden del archivo. Devuelve cuántos vio.
  FUNCTION aplicar_lote(p_fecha DATE, p_tamano PLS_INTEGER) RETURN PLS_INTEGER;
  -- Comprueba que no falte ni sobre un centavo y cierra el día.
  PROCEDURE cuadrar(p_fecha DATE);
END cierre;
/

CREATE OR REPLACE PACKAGE BODY cierre AS

  PROCEDURE negar(p_numero PLS_INTEGER, p_texto VARCHAR2) IS
  BEGIN
    RAISE_APPLICATION_ERROR(p_numero, p_texto);
  END;

  PROCEDURE abrir(p_fecha DATE, p_huella VARCHAR2, p_pagos PLS_INTEGER, p_centavos NUMBER) IS
    v_huella cierres.huella%TYPE;
    v_otra   DATE;
  BEGIN
    SELECT MAX(huella) INTO v_huella FROM cierres WHERE fecha = p_fecha;
    IF v_huella = p_huella THEN
      RETURN;
    ELSIF v_huella IS NOT NULL THEN
      negar(-20001, 'El archivo cambió desde que empezó el cierre. Usa el original.');
    END IF;

    SELECT MAX(fecha) INTO v_otra FROM cierres WHERE estado = 'ABIERTO';
    IF v_otra IS NOT NULL THEN
      negar(-20002, 'Falta terminar el cierre del ' || TO_CHAR(v_otra, 'YYYY-MM-DD') || '.');
    END IF;
    SELECT MAX(fecha) INTO v_otra FROM cierres WHERE fecha > p_fecha;
    IF v_otra IS NOT NULL THEN
      negar(-20003, 'Ya se cerró un día posterior: ' || TO_CHAR(v_otra, 'YYYY-MM-DD') || '.');
    END IF;

    INSERT INTO cierres (fecha, huella, pagos, centavos) VALUES (p_fecha, p_huella, p_pagos, p_centavos);
    INSERT INTO saldos (fecha, cuenta, inicial) SELECT p_fecha, id, saldo FROM cuentas;
  END;

  FUNCTION aplicar_lote(p_fecha DATE, p_tamano PLS_INTEGER) RETURN PLS_INTEGER IS
    CURSOR c_lote IS
      SELECT p.renglon, p.origen, p.destino, p.centavos,
             CASE WHEN EXISTS (SELECT 1 FROM pagos q
                                WHERE q.folio = p.folio
                                  AND (q.fecha < p.fecha OR (q.fecha = p.fecha AND q.renglon < p.renglon)))
                  THEN 1 ELSE 0 END AS repetido
        FROM pagos p
       WHERE p.fecha = p_fecha AND p.estado = 'PENDIENTE'
       ORDER BY p.renglon
       FETCH FIRST p_tamano ROWS ONLY;
    TYPE t_lote    IS TABLE OF c_lote%ROWTYPE;
    TYPE t_textos  IS TABLE OF VARCHAR2(20) INDEX BY PLS_INTEGER;
    TYPE t_numeros IS TABLE OF NUMBER INDEX BY PLS_INTEGER;
    TYPE t_cuentas IS TABLE OF cuentas%ROWTYPE;
    v_lote       t_lote;
    v_cuentas    t_cuentas;
    v_ids        sys.odcinumberlist := sys.odcinumberlist();
    v_saldo      t_numeros;
    v_bloqueada  t_numeros;
    v_motivo     t_textos;
    v_estado     cierres.estado%TYPE;
    -- Los renglones de asientos y saldos que se escriben al final, de un solo golpe.
    a_renglon    t_numeros;
    a_cuenta     t_numeros;
    a_centavos   t_numeros;
    n            PLS_INTEGER := 0;

    PROCEDURE anotar(p_renglon NUMBER, p_cuenta NUMBER, p_centavos NUMBER) IS
    BEGIN
      n := n + 1;
      a_renglon(n)  := p_renglon;
      a_cuenta(n)   := p_cuenta;
      a_centavos(n) := p_centavos;
      v_saldo(p_cuenta) := v_saldo(p_cuenta) + p_centavos;
    END;
  BEGIN
    -- Bloquea el día: si por error hubiera dos procesos, sus lotes irían uno tras otro.
    SELECT estado INTO v_estado FROM cierres WHERE fecha = p_fecha FOR UPDATE;
    IF v_estado <> 'ABIERTO' THEN
      negar(-20004, 'Ese día ya está cerrado.');
    END IF;

    OPEN c_lote;
    FETCH c_lote BULK COLLECT INTO v_lote;
    CLOSE c_lote;
    IF v_lote.COUNT = 0 THEN
      RETURN 0;
    END IF;

    FOR i IN 1 .. v_lote.COUNT LOOP
      v_ids.EXTEND(2);
      v_ids(2 * i - 1) := v_lote(i).origen;
      v_ids(2 * i)     := v_lote(i).destino;
    END LOOP;
    SELECT * BULK COLLECT INTO v_cuentas FROM cuentas
     WHERE id IN (SELECT column_value FROM TABLE(v_ids)) ORDER BY id FOR UPDATE;
    FOR i IN 1 .. v_cuentas.COUNT LOOP
      v_saldo(v_cuentas(i).id)     := v_cuentas(i).saldo;
      v_bloqueada(v_cuentas(i).id) := v_cuentas(i).bloqueada;
    END LOOP;

    -- Uno por uno y en orden: un pago puede depender del dinero que entró en el anterior.
    FOR i IN 1 .. v_lote.COUNT LOOP
      v_motivo(i) := CASE
        WHEN v_lote(i).repetido = 1                THEN 'FOLIO_REPETIDO'
        WHEN v_lote(i).origen = v_lote(i).destino  THEN 'MISMA_CUENTA'
        WHEN NOT v_saldo.EXISTS(v_lote(i).origen)  THEN 'SIN_CUENTA_ORIGEN'
        WHEN NOT v_saldo.EXISTS(v_lote(i).destino) THEN 'SIN_CUENTA_DESTINO'
        WHEN v_bloqueada(v_lote(i).origen) = 1 OR v_bloqueada(v_lote(i).destino) = 1 THEN 'CUENTA_BLOQUEADA'
        WHEN v_saldo(v_lote(i).origen) < v_lote(i).centavos THEN 'SIN_FONDOS'
      END;
      IF v_motivo(i) IS NULL THEN
        anotar(v_lote(i).renglon, v_lote(i).origen, -v_lote(i).centavos);
        anotar(v_lote(i).renglon, v_lote(i).destino, v_lote(i).centavos);
      END IF;
    END LOOP;

    FORALL i IN 1 .. v_lote.COUNT
      UPDATE pagos SET estado = NVL2(v_motivo(i), 'RECHAZADO', 'APLICADO'), motivo = v_motivo(i)
       WHERE fecha = p_fecha AND renglon = v_lote(i).renglon;
    FORALL i IN 1 .. n
      INSERT INTO asientos (fecha, renglon, cuenta, centavos) VALUES (p_fecha, a_renglon(i), a_cuenta(i), a_centavos(i));
    FOR i IN 1 .. v_cuentas.COUNT LOOP
      v_cuentas(i).saldo := v_saldo(v_cuentas(i).id);
    END LOOP;
    FORALL i IN 1 .. v_cuentas.COUNT
      UPDATE cuentas SET saldo = v_cuentas(i).saldo WHERE id = v_cuentas(i).id;
    RETURN v_lote.COUNT;
  END;

  PROCEDURE cuadrar(p_fecha DATE) IS
    v_cuantos NUMBER;
  BEGIN
    SELECT COUNT(*) INTO v_cuantos FROM cierres c
     WHERE fecha = p_fecha
       AND (pagos, centavos) IN (SELECT COUNT(*), NVL(SUM(p.centavos), 0) FROM pagos p WHERE p.fecha = p_fecha);
    IF v_cuantos = 0 THEN
      negar(-20009, 'No cuadra: los pagos cargados no son los del archivo.');
    END IF;

    SELECT COUNT(*) INTO v_cuantos FROM pagos WHERE fecha = p_fecha AND estado = 'PENDIENTE';
    IF v_cuantos > 0 THEN
      negar(-20010, 'No cuadra: quedan ' || v_cuantos || ' pagos pendientes.');
    END IF;

    -- Cada pago aplicado sale de una cuenta y entra completo en la otra. Uno rechazado no mueve nada.
    SELECT COUNT(*) INTO v_cuantos FROM (
      SELECT p.renglon
        FROM pagos p LEFT JOIN asientos a ON a.fecha = p.fecha AND a.renglon = p.renglon
       WHERE p.fecha = p_fecha
       GROUP BY p.renglon, p.estado, p.origen, p.destino, p.centavos
      HAVING NVL(SUM(CASE WHEN a.cuenta = p.origen THEN a.centavos END), 0)  <> CASE p.estado WHEN 'APLICADO' THEN -p.centavos ELSE 0 END
          OR NVL(SUM(CASE WHEN a.cuenta = p.destino THEN a.centavos END), 0) <> CASE p.estado WHEN 'APLICADO' THEN p.centavos ELSE 0 END
          OR COUNT(a.cuenta) <> CASE p.estado WHEN 'APLICADO' THEN 2 ELSE 0 END);
    IF v_cuantos > 0 THEN
      negar(-20011, 'No cuadra: ' || v_cuantos || ' pagos no coinciden con sus asientos.');
    END IF;

    UPDATE saldos s SET final = (SELECT saldo FROM cuentas c WHERE c.id = s.cuenta) WHERE fecha = p_fecha;
    SELECT COUNT(*) INTO v_cuantos
      FROM saldos s LEFT JOIN (SELECT cuenta, SUM(centavos) AS movido FROM asientos WHERE fecha = p_fecha GROUP BY cuenta) a ON a.cuenta = s.cuenta
     WHERE s.fecha = p_fecha AND s.final <> s.inicial + NVL(a.movido, 0);
    IF v_cuantos > 0 THEN
      negar(-20012, 'No cuadra: ' || v_cuantos || ' cuentas tienen un saldo que sus movimientos no explican.');
    END IF;

    UPDATE cierres SET estado = 'CERRADO', fin = SYSTIMESTAMP WHERE fecha = p_fecha;
  END;
END cierre;
/
