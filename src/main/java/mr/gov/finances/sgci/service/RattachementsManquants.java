package mr.gov.finances.sgci.service;

import java.util.ArrayList;
import java.util.List;

import mr.gov.finances.sgci.domain.entity.CertificatCredit;
import mr.gov.finances.sgci.domain.entity.DemandeCorrection;

/**
 * Ce qui manque à un crédit repris de l'ancienne application : le relevé ne donne que le NIF et la
 * référence du marché, le reste se rattache plus tard. Un crédit né dans l'application n'est jamais concerné.
 */
public final class RattachementsManquants {

    public static final String ENTREPRISE = "ENTREPRISE";
    public static final String AUTORITE = "AUTORITE";
    public static final String CONVENTION = "CONVENTION";
    public static final String MARCHE = "MARCHE";

    private RattachementsManquants() {
    }

    public static List<String> de(CertificatCredit c) {
        if (c == null || !NumerotationDossiersService.estArchive(c)) {
            return List.of();
        }
        DemandeCorrection d = c.getDemandeCorrection();
        List<String> manquants = new ArrayList<>();
        if (c.getEntreprise() == null) {
            manquants.add(ENTREPRISE);
        }
        if (d == null || d.getAutoriteContractante() == null) {
            manquants.add(AUTORITE);
        }
        if (d == null || d.getConvention() == null) {
            manquants.add(CONVENTION);
        }
        if (d == null || d.getMarche() == null) {
            manquants.add(MARCHE);
        }
        return manquants;
    }
}
