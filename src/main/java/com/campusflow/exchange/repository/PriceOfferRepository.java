package com.campusflow.exchange.repository;

import com.campusflow.exchange.entity.PriceOffer;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

public interface PriceOfferRepository extends JpaRepository<PriceOffer, Long> {

    List<PriceOffer> findByExchangeRequestIdOrderByIdAsc(Long exchangeRequestId);

    long countByExchangeRequestId(Long exchangeRequestId);
}
