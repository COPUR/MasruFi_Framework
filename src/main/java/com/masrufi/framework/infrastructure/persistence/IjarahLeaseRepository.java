
package com.masrufi.framework.infrastructure.persistence;

import com.masrufi.framework.domain.ijarah.IjarahLease;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

@Repository
public interface IjarahLeaseRepository extends JpaRepository<IjarahLease, String> {
}
