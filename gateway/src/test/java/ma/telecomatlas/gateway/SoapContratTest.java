package ma.telecomatlas.gateway;

import org.junit.jupiter.api.Test;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

import javax.xml.parsers.DocumentBuilderFactory;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;
import java.util.TreeSet;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Contrat SOAP de la capacité 2 : les WSDL du legacy sont conservés dans contracts/ (ils ne changent pas).
 * Ces tests garantissent que chaque opération du WSDL a un droit dans SoapOperations, et inversement :
 * une opération oubliée serait refusée par défaut (cas gênant), une opération disparue du WSDL rendrait la table périmée.
 */
class SoapContratTest {

    private static final String WSDL_NS = "http://schemas.xmlsoap.org/wsdl/";

    /** Noms des opérations déclarées dans les portType du WSDL. */
    private static Set<String> operationsDuWsdl(String fichier) throws Exception {
        // Maven fixe "basedir" sur le dossier du module (gateway/) ; contracts/ est à la racine du dépôt.
        Path wsdl = Path.of(System.getProperty("basedir", ".")).resolve("../contracts").resolve(fichier).normalize();
        assertThat(wsdl).as("WSDL conservé dans contracts/").exists();

        DocumentBuilderFactory fabrique = DocumentBuilderFactory.newInstance();
        fabrique.setNamespaceAware(true);
        fabrique.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
        Document doc;
        try (InputStream in = Files.newInputStream(wsdl)) {
            doc = fabrique.newDocumentBuilder().parse(in);
        }

        Set<String> noms = new TreeSet<>();
        NodeList portTypes = doc.getElementsByTagNameNS(WSDL_NS, "portType");
        for (int i = 0; i < portTypes.getLength(); i++) {
            NodeList operations = ((Element) portTypes.item(i)).getElementsByTagNameNS(WSDL_NS, "operation");
            for (int j = 0; j < operations.getLength(); j++) {
                noms.add(((Element) operations.item(j)).getAttribute("name"));
            }
        }
        return noms;
    }

    private static void verifier(String fichier, Set<String> classees) throws Exception {
        Set<String> duWsdl = operationsDuWsdl(fichier);
        assertThat(duWsdl).as("opérations lues dans " + fichier).isNotEmpty();

        Set<String> oubliees = new TreeSet<>(duWsdl);
        oubliees.removeAll(classees);
        assertThat(oubliees).as("opérations du WSDL sans droit dans SoapOperations (refusées par défaut)").isEmpty();

        Set<String> perimees = new TreeSet<>(classees);
        perimees.removeAll(duWsdl);
        assertThat(perimees).as("opérations de SoapOperations absentes du WSDL").isEmpty();
    }

    @Test
    void chaqueOperationDeAbonnementServiceEstClasseeEtInversement() throws Exception {
        verifier("AbonnementService.wsdl", SoapOperations.ABONNEMENT.keySet());
    }

    @Test
    void chaqueOperationDePortabiliteServiceEstClasseeEtInversement() throws Exception {
        verifier("PortabiliteService.wsdl", SoapOperations.PORTABILITE.keySet());
    }

    @Test
    void lesDeuxWsdlGardentLeNamespaceAttendu() throws Exception {
        for (String fichier : new String[]{"AbonnementService.wsdl", "PortabiliteService.wsdl"}) {
            Path wsdl = Path.of(System.getProperty("basedir", ".")).resolve("../contracts").resolve(fichier).normalize();
            assertThat(Files.readString(wsdl)).contains("targetNamespace=\"" + SoapOperations.NAMESPACE + "\"");
        }
    }
}
