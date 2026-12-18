package mx.fnconcretos.comercial.repository;

import mx.fnconcretos.comercial.entity.ContactoCliente;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface ContactoClienteRepository extends JpaRepository<ContactoCliente, Long> {
    List<ContactoCliente> findByClienteId(Long clienteId);

    /** Para validar que un contactoId recibido en una solicitud (ej. enviar WhatsApp a varios
     * destinatarios) de verdad pertenece al cliente del recurso que se esta enviando. */
    Optional<ContactoCliente> findByIdAndClienteId(Long id, Long clienteId);
}
