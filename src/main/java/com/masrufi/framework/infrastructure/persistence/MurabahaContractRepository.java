
package com.masrufi.framework.infrastructure.persistence;

import com.masrufi.framework.domain.murabaha.MurabahaContract;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

@Repository
public interface MurabahaContractRepository extends JpaRepository<MurabahaContract, String> {
}
