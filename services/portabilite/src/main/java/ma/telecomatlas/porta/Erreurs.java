package ma.telecomatlas.porta;

import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

/** Erreurs au format RFC 9457. */
@RestControllerAdvice
public class Erreurs extends ResponseEntityExceptionHandler {
    @ExceptionHandler(DuplicateKeyException.class)
    ProblemDetail doublon(DuplicateKeyException e) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT, "Une demande est déjà en cours pour ce numéro");
    }
}
