package es.bitacora26.movil;

/**
 * La emisora conectada, vista desde el programa. Hay dos formas de hablar con ella:
 *  - RigOmni: por OmniRig (como siempre).
 *  - RigDirecto: Bitácora 26 habla con la emisora por su puerto COM, sin OmniRig.
 * Las propiedades y los valores son los de OmniRig ("Freq", "Mode", "Tx"... y sus códigos PM_...),
 * así el resto del programa no sabe ni necesita saber por dónde va.
 */
interface RigCat {
    int getInt(String propiedad);
    String getTexto(String propiedad);
    double getDouble(String propiedad);
    void put(String propiedad, int valor);
    /** ¿Se puede escribir este parámetro (PM_PARAM_...) directamente? */
    boolean seEscribe(int parametro);
    /** Orden directa sin esperar respuesta (por ejemplo "NB1;"). */
    void orden(String comando);
    /** Pregunta que contesta con texto terminado en ";" (la respuesta llega a quien escucha). */
    void pregunta(String comando);
    /** Orden en bytes (Icom CI-V). */
    void ordenBytes(byte[] trama);
    void borrarRit();
    void splitMode(int rx, int tx);

}
