package com.masrufi.framework.domain.murabaha.journey;

import java.util.Optional;

public interface ShariaBoardRuleCatalog {
    Optional<ShariaBoardRuleSet> findByVersion(String ruleVersion);
}
