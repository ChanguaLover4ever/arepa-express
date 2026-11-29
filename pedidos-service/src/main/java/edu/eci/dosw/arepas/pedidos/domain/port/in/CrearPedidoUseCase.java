package edu.eci.dosw.arepas.pedidos.domain.port.in;

import edu.eci.dosw.arepas.pedidos.domain.model.CrearPedidoRequest;

public interface CrearPedidoUseCase {
    String crear(CrearPedidoRequest pedido);
}
