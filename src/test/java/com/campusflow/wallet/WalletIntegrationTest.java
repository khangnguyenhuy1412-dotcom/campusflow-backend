package com.campusflow.wallet;

import static org.assertj.core.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.campusflow.common.exception.ApiException;
import com.campusflow.support.IntegrationTest;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

class WalletIntegrationTest extends IntegrationTest {
    private static final String MINE = "/api/users/me/wallet";
    @Autowired WalletService service;
    @Autowired WalletQueries queries;

    private long setup(long user) {
        service.demo(user);
        service.saveBank(user,null,new WalletService.BankInput("Campus Bank","1234","An"));
        return queries.member(user,0).banks().getFirst().id();
    }

    private long order(long user,long bank,long amount) {
        service.request(user,new WalletService.Request(bank,amount,UUID.randomUUID()));
        return queries.member(user,0).withdrawals().getFirst().id();
    }

    @Test
    void protectedEndpointsAndJson() throws Exception {
        var student=registerVerifiedUser("WalletOwner");
        var admin=withRole(registerVerifiedUser("Finance"),"ROLE_ADMIN");
        mockMvc.perform(get(MINE)).andExpect(status().isUnauthorized());
        mockMvc.perform(as(admin,get(MINE))).andExpect(status().isForbidden());
        mockMvc.perform(as(registerUser("Unverified"),post(MINE+"/demo"))).andExpect(status().isForbidden());
        mockMvc.perform(as(student,post(MINE+"/demo"))).andExpect(status().isNoContent());
        mockMvc.perform(as(student,withJson(post(MINE+"/banks"),Map.of("bank","Uni Bank","number","1234","holder","Lan"))))
                .andExpect(status().isNoContent());
        long bank=queries.member(student.id(),0).banks().getFirst().id();
        mockMvc.perform(as(student,withJson(post(MINE+"/withdrawals"),
                Map.of("bankId",bank,"amount","1.25","key",UUID.randomUUID())))).andExpect(status().isBadRequest());
        mockMvc.perform(as(student,withJson(post(MINE+"/withdrawals"),
                Map.of("bankId",bank,"amount","500000","key",UUID.randomUUID())))).andExpect(status().isNoContent());
        mockMvc.perform(as(student,get(MINE))).andExpect(status().isOk()).andExpect(jsonPath("$.balance.held").value(500000));
    }

    @Test
    void snapshotDefaultAndOwnership() throws Exception {
        long user=registerVerifiedUser("Snapshot").id(),other=registerVerifiedUser("Other").id();
        long bank=setup(user);
        assertThatThrownBy(() -> service.demo(user)).isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> service.changeBank(other,bank,true)).isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> order(other,bank,1)).isInstanceOf(ApiException.class);
        long id=order(user,bank,100);
        assertThatThrownBy(() -> service.cancel(other,id)).isInstanceOf(ApiException.class);
        service.saveBank(user,null,new WalletService.BankInput("Uni Bank","5678","Ha"));
        long second=queries.member(user,0).banks().getLast().id();
        service.changeBank(user,second,false);
        assertThat(queries.member(user,0).banks().getFirst().id()).isEqualTo(second);
        service.changeBank(user,second,true);
        service.saveBank(user,bank,new WalletService.BankInput("Green Bank","9999","Test"));
        var data=queries.member(user,0);
        assertThat(data.banks().getFirst().preferred()).isTrue();
        assertThat(data.withdrawals().getFirst().destination()).contains("SIM-1234");
        assertThatThrownBy(() -> order(user,bank,10)).isInstanceOf(ApiException.class);
        service.cancel(user,id);
        assertThatThrownBy(() -> service.cancel(user,id)).isInstanceOf(ApiException.class);
        assertThat(queries.member(user,0).balance().available()).isEqualTo(500000);
    }

    private int race(Runnable a,Runnable b) throws Exception {
        try(var pool=Executors.newFixedThreadPool(2)) {
            CountDownLatch start=new CountDownLatch(2);
            var results=java.util.List.of(a,b).stream().map(job -> pool.submit(() -> {
                start.countDown();
                start.await();
                try { job.run(); return 1; } catch(ApiException ex) { return 0; }
            })).toList();
            return results.get(0).get(15,TimeUnit.SECONDS)+results.get(1).get(15,TimeUnit.SECONDS);
        }
    }

    @Test
    void concurrentRequestsAndDecisions() throws Exception {
        long user=registerVerifiedUser("ConcurrentWallet").id(),bank=setup(user);
        var request=new WalletService.Request(bank,10000,UUID.randomUUID());
        Runnable repeat=() -> service.request(user,request);
        assertThat(race(repeat,repeat)).isEqualTo(2);
        assertThat(queries.member(user,0).withdrawals()).hasSize(1);
        assertThatThrownBy(() -> service.request(user,new WalletService.Request(bank,5,request.key())))
                .isInstanceOf(ApiException.class);
        Runnable reserve=() -> order(user,bank,400000);
        assertThat(race(reserve,reserve)).isEqualTo(1);
        var data=queries.member(user,0);
        assertThat(data.balance().available()).isEqualTo(90000);
    }
}
