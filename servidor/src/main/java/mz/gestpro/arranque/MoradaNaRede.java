package mz.gestpro.arranque;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.util.List;
import java.util.stream.Stream;
import mz.gestpro.contratos.MoradaDoServidor;
import org.springframework.core.env.Environment;

/** As moradas lêem-se a cada pedido: a rede pode mudar com o servidor ligado. O porto só existe depois de ele arrancar. */
record MoradaNaRede(String impressaoDigital, Environment ambiente) implements MoradaDoServidor {
    @Override
    public List<String> enderecos() {
        var porto = ambiente.getRequiredProperty("local.server.port");
        try {
            return NetworkInterface.networkInterfaces().flatMap(MoradaNaRede::daRede).map(a -> "https://" + a.getHostAddress() + ":" + porto).sorted().toList();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** Só IPv4: é o que se consegue ditar e escrever à mão. */
    private static Stream<InetAddress> daRede(NetworkInterface placa) {
        try {
            if (!placa.isUp()) return Stream.empty();
        } catch (IOException e) {
            return Stream.empty(); // desapareceu entretanto
        }
        return placa.inetAddresses().filter(a -> a instanceof Inet4Address && !a.isLoopbackAddress() && !a.isLinkLocalAddress());
    }
}
