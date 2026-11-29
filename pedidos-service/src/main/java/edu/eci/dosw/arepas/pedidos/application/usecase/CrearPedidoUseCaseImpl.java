package edu.eci.dosw.arepas.pedidos.application.usecase;

import edu.eci.dosw.arepas.pedidos.domain.model.CrearPedidoRequest;
import edu.eci.dosw.arepas.pedidos.domain.port.in.CrearPedidoUseCase;
import java.util.UUID;
import org.springframework.stereotype.Service;

@Service
public class CrearPedidoUseCaseImpl implements CrearPedidoUseCase {
    @Override
    public String crear(CrearPedidoRequest pedido) {
        return UUID.randomUUID().toString().substring(0, 8);
    }
}
