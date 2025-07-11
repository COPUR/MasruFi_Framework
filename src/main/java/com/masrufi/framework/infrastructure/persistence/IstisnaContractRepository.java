
package com.masrufi.framework.infrastructure.persistence;

import com.masrufi.framework.domain.istisna.IstisnaContract;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

@Repository
public interface IstisnaContractRepository extends JpaRepository<IstisnaContract, String> {
}
