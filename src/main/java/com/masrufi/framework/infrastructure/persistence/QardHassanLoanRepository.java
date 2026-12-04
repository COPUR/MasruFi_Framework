
package com.masrufi.framework.infrastructure.persistence;

import com.masrufi.framework.domain.qardhassan.QardHassanLoan;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public interface QardHassanLoanRepository extends JpaRepository<QardHassanLoan, String> {
    List<QardHassanLoan> findByBorrowerId(String borrowerId);

    List<QardHassanLoan> findByLenderId(String lenderId);
}
