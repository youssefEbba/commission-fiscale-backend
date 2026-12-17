package mr.gov.finances.sgci.repository;

import mr.gov.finances.sgci.domain.entity.TexteDocument;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface TexteDocumentRepository extends JpaRepository<TexteDocument, Long> {

    Optional<TexteDocument> findByCle(String cle);

    boolean existsByCle(String cle);

    List<TexteDocument> findAllByOrderByCleAsc();
}
