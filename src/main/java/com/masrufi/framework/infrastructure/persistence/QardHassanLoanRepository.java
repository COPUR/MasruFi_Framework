
package com.masrufi.framework.infrastructure.persistence;

import com.masrufi.framework.domain.qardhassan.QardHassanLoan;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

@Repository
public interface QardHassanLoanRepository extends JpaRepository<QardHassanLoan, String> {
}
