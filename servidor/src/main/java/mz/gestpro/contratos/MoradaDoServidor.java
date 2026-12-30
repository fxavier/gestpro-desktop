package mz.gestpro.contratos;

import java.util.List;

/** Como um Posto novo encontra e reconhece este servidor. Nada aqui é secreto. */
public interface MoradaDoServidor {
    /** SHA-256 do SubjectPublicKeyInfo do certificado HTTPS, em hexadecimal minúsculo. */
    String impressaoDigital();

    /** Origens HTTPS nas redes desta máquina, por exemplo https://192.168.1.10:8443. Vazia sem rede. */
    List<String> enderecos();
}
