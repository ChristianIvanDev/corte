-- El dinero va en centavos enteros.
CREATE TABLE cuentas (
  id        NUMBER(9)  PRIMARY KEY,
  saldo     NUMBER(18) NOT NULL CHECK (saldo >= 0),
  bloqueada NUMBER(1)  DEFAULT 0 NOT NULL CHECK (bloqueada IN (0, 1))
);

CREATE TABLE cierres (
  fecha  DATE PRIMARY KEY CHECK (fecha = TRUNC(fecha)),
  huella   CHAR(64) NOT NULL,
  pagos    NUMBER(9)  NOT NULL,
  centavos NUMBER(18) NOT NULL,
  estado VARCHAR2(8) DEFAULT 'ABIERTO' NOT NULL CHECK (estado IN ('ABIERTO', 'CERRADO')),
  inicio TIMESTAMP DEFAULT SYSTIMESTAMP NOT NULL,
  fin    TIMESTAMP
);

CREATE TABLE saldos (
  fecha   DATE       NOT NULL REFERENCES cierres,
  cuenta  NUMBER(9)  NOT NULL REFERENCES cuentas,
  inicial NUMBER(18) NOT NULL,
  final   NUMBER(18),
  PRIMARY KEY (fecha, cuenta)
);

CREATE TABLE pagos (
  fecha    DATE         NOT NULL REFERENCES cierres,
  renglon  NUMBER(9)    NOT NULL,
  folio    VARCHAR2(20) NOT NULL,
  origen   NUMBER(9)    NOT NULL,
  destino  NUMBER(9)    NOT NULL,
  centavos NUMBER(15)   NOT NULL CHECK (centavos > 0),
  estado   VARCHAR2(9)  DEFAULT 'PENDIENTE' NOT NULL CHECK (estado IN ('PENDIENTE', 'APLICADO', 'RECHAZADO')),
  motivo   VARCHAR2(20),
  PRIMARY KEY (fecha, renglon),
  CHECK ((estado = 'RECHAZADO' AND motivo IS NOT NULL) OR (estado <> 'RECHAZADO' AND motivo IS NULL))
);
CREATE INDEX pagos_folio ON pagos (folio, fecha, renglon);
CREATE INDEX pagos_estado ON pagos (fecha, estado, renglon);

-- La llave impide que un mismo pago toque dos veces la misma cuenta, pase lo que pase en el programa.
CREATE TABLE asientos (
  fecha    DATE       NOT NULL,
  renglon  NUMBER(9)  NOT NULL,
  cuenta   NUMBER(9)  NOT NULL REFERENCES cuentas,
  centavos NUMBER(16) NOT NULL CHECK (centavos <> 0),
  PRIMARY KEY (fecha, renglon, cuenta),
  FOREIGN KEY (fecha, renglon) REFERENCES pagos
);

-- Quien tiene bloqueado este renglón es el único que puede cerrar. Si el proceso muere, Oracle lo suelta.
CREATE TABLE turno (id NUMBER(1) PRIMARY KEY CHECK (id = 1));
INSERT INTO turno VALUES (1);
