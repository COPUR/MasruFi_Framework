
package com.masrufi.framework.infrastructure.persistence;

import com.masrufi.framework.domain.musharakah.MusharakahPartnership;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

@Repository
public interface MusharakahPartnershipRepository extends JpaRepository<MusharakahPartnership, String> {
}
