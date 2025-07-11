
package com.masrufi.framework.infrastructure.persistence;

import com.masrufi.framework.domain.salam.SalamContract;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

@Repository
public interface SalamContractRepository extends JpaRepository<SalamContract, String> {
}
