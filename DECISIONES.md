# Decisiones

**El dinero se mueve en PL/SQL y no en Java.** Un lote de mil pagos toca unas dos mil cuentas. En Java habría que traerlas y devolverlas por la red; en Oracle se leen y se escriben de un golpe con `BULK COLLECT` y `FORALL`. Java se queda con el archivo, los pasos y los reportes.

**Hasta dónde va se lee de los pagos, no de Spring Batch.** Al principio la carga usaba la memoria del lector de Spring Batch. Pero si la conexión muere justo al guardar, nadie sabe si el lote entró, y esa memoria puede contradecir a la tabla. Ahora sigue desde el último renglón guardado.

**Se corrige el estado «desconocido» de Spring Batch.** En ese mismo caso, Spring Batch se niega a repetir el trabajo hasta que alguien lo revise a mano. Es una precaución correcta si no se sabe qué pasó; aquí sí se sabe, porque los pagos lo dicen. La prueba que tira las conexiones encontró este problema.

**Un renglón bloqueado y no una columna «en proceso».** Una columna se queda encendida si el proceso muere y alguien tiene que limpiarla. Un bloqueo dura lo que dura la conexión.

**Primero se revisa el archivo completo.** Un renglón malo a la mitad dejaría medio día pagado y una decisión difícil. Se lee dos veces, pero no se mueve nada hasta saber que está bien.

**Un día que no cuadra se queda abierto.** El programa no intenta arreglarlo: dice qué no coincide y termina con `2`. Tampoco deja abrir otro día.

**Centavos enteros.** Ni `double` ni decimales: no hay nada que redondear.

**Oracle de verdad en las pruebas.** Una base que lo imita no habría mostrado que esta versión avisa «ocupado» con `ORA-00054` y no con `ORA-30006`.
