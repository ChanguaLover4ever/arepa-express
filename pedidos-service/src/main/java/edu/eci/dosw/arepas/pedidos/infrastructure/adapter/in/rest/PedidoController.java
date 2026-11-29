package edu.eci.dosw.arepas.pedidos.infrastructure.adapter.in.rest;

import edu.eci.dosw.arepas.pedidos.domain.model.CrearPedidoRequest;
import edu.eci.dosw.arepas.pedidos.domain.port.in.CrearPedidoUseCase;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/pedidos")
public class PedidoController {

    private final CrearPedidoUseCase crearPedido;

    public PedidoController(CrearPedidoUseCase crearPedido) {
        this.crearPedido = crearPedido;
    }

    @PostMapping
    public ResponseEntity<Map<String, String>> crear(@RequestBody CrearPedidoRequest pedido) {
        String id = crearPedido.crear(pedido);
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(Map.of("pedidoId", id, "estado", "RECIBIDO"));
    }
}
