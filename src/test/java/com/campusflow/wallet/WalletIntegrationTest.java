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
    private static final String ADMIN = "/api/admin/finance";
    @Autowired WalletService service;
    @Autowired WalletQueries queries;

    private long admin() throws Exception {
        return withRole(registerVerifiedUser("FinanceAdmin"),"ROLE_ADMIN").id();
    }

    private long setup(long user) {
        service.demo(user);
        service.saveBank(user,null,new WalletService.BankInput("Campus Bank","1234","An"));
        return queries.member(user,0).banks().getFirst().id();
    }

    private long order(long user,long bank,long amount) {
        service.request(user,new WalletService.Request(bank,amount,UUID.randomUUID()));
        return queries.member(user,0).withdrawals().getFirst().id();
    }

    private void move(long actor,long id,String state) {
        service.decide(actor,id,new WalletService.Decision(state,"Kiểm tra","SIM-TEST-"+id));
    }

    @Test
    void protectedEndpointsAndJson() throws Exception {
        var student=registerVerifiedUser("WalletOwner");
        var admin=withRole(registerVerifiedUser("Finance"),"ROLE_ADMIN");
        mockMvc.perform(get(MINE)).andExpect(status().isUnauthorized());
        mockMvc.perform(as(student,get(ADMIN))).andExpect(status().isForbidden());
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
        long id=queries.member(student.id(),0).withdrawals().getFirst().id();
        mockMvc.perform(as(student,withJson(post(ADMIN+"/withdrawals/"+id),Map.of("status","PROCESSING"))))
                .andExpect(status().isForbidden());
        mockMvc.perform(as(admin,withJson(post(ADMIN+"/withdrawals/"+id),Map.of("status","PROCESSING"))))
                .andExpect(status().isNoContent());
        mockMvc.perform(as(admin,get(ADMIN).param("state","PROCESSING").param("userId",student.id().toString())))
                .andExpect(status().isOk()).andExpect(jsonPath("$.withdrawals[0].id").value(id));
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

    @Test
    void reviewAndReconciliation() throws Exception {
        long admin=admin(),other=admin(),user=registerVerifiedUser("Paid").id(),bank=setup(user);
        long id=order(user,bank,200000);
        assertThatThrownBy(() -> move(admin,id,"COMPLETED")).isInstanceOf(ApiException.class);
        move(admin,id,"PROCESSING");
        assertThatThrownBy(() -> service.cancel(user,id)).isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> move(other,id,"COMPLETED")).isInstanceOf(ApiException.class);
        move(admin,id,"REVIEW_REQUIRED");
        assertThat(queries.member(user,0).balance().held()).isEqualTo(200000);
        move(admin,id,"COMPLETED");
        assertThatThrownBy(() -> move(admin,id,"COMPLETED")).isInstanceOf(ApiException.class);
        long retry=order(user,bank,100);
        move(admin,retry,"PROCESSING");
        assertThatThrownBy(() -> service.decide(admin,retry,new WalletService.Decision("COMPLETED",null,"SIM-TEST-"+id)))
                .isInstanceOf(ApiException.class);
        move(admin,retry,"FAILED");
        move(admin,order(user,bank,200),"REJECTED");
        var data=queries.member(user,0);
        assertThat(data.balance().available()).isEqualTo(300000);
        assertThat(data.balance().held()).isZero();
        assertThat(data.events().getFirst().actorId()).isEqualTo(admin);
        var summary=queries.admin(admin,null,null,0).summary();
        assertThat(summary.discrepancies()).isZero();
        assertThat(summary.funded()+summary.distributed()).isEqualTo(summary.paid()+summary.available()+summary.held());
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
        long user=registerVerifiedUser("ConcurrentWallet").id(),bank=setup(user),admin=admin();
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
        long id=data.withdrawals().getFirst().id();
        assertThat(race(() -> service.cancel(user,id),() -> move(admin,id,"PROCESSING"))).isEqualTo(1);
        assertThat(queries.admin(admin,null,null,0).summary().discrepancies()).isZero();
    }

    @Test
    void reconcileDetectsDifferencesAndPagesEvents() throws Exception {
        long user=registerVerifiedUser("WalletAudit").id(),admin=admin(),bank=setup(user);
        for (int i=0;i<11;i++) service.cancel(user,order(user,bank,1));
        assertThat(queries.member(user,0).events()).hasSize(21);
        assertThat(queries.member(user,1).events()).hasSize(4);
        assertThat(queries.admin(admin,user,"CANCELLED",0).withdrawals()).hasSize(11);
        jdbcTemplate.update("UPDATE sim_wallets SET available=available-1 WHERE user_id=?",user);
        try {
            assertThat(queries.admin(admin,null,null,0).summary().discrepancies()).isPositive();
        } finally {
            jdbcTemplate.update("UPDATE sim_wallets SET available=available+1 WHERE user_id=?",user);
        }
    }

    @Test
    void onlyOneAdminCanClaimAndOnlyOneCreditIsIssued() throws Exception {
        long user=registerVerifiedUser("WalletCredit").id(),first=admin(),second=admin();
        Runnable credit=() -> service.demo(user);
        assertThat(race(credit,credit)).isEqualTo(1);
        service.saveBank(user,null,new WalletService.BankInput("Uni Bank","123456","Demo"));
        long bank=queries.member(user,0).banks().getFirst().id();
        assertThatThrownBy(() -> service.saveBank(user,null,new WalletService.BankInput("Uni Bank","123456","Duplicate")))
                .isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> order(user,bank,-100)).isInstanceOf(ApiException.class);
        long id=order(user,bank,500000);
        assertThat(race(() -> move(first,id,"PROCESSING"),() -> move(second,id,"PROCESSING"))).isEqualTo(1);
        var member=queries.member(user,0);
        long actor=member.withdrawals().getFirst().operatorId();
        assertThatThrownBy(() -> service.decide(actor,id,new WalletService.Decision("COMPLETED",null,"")))
                .isInstanceOf(ApiException.class);
        move(actor,id,"REVIEW_REQUIRED");
        move(actor,id,"FAILED");
        assertThat(queries.member(user,0).balance().available()).isEqualTo(500000);
        assertThat(queries.member(user,0).balance().held()).isZero();
    }

    @Autowired private FinanceAudit audit;

    @Test
    void auditIsRestrictedEvenAfterAdminRoleRevocation() throws Exception {
        var student=registerVerifiedUser("AuditStudent");
        var mod=withRole(registerVerifiedUser("AuditMod"),"ROLE_MODERATOR");
        var admin=withRole(registerVerifiedUser("AuditAdmin"),"ROLE_ADMIN");
        String url=ADMIN+"/audit";
        for (var path : java.util.List.of(url,url+"/WALLET/"+student.id())) {
            mockMvc.perform(get(path)).andExpect(status().isUnauthorized());
            mockMvc.perform(as(student,get(path))).andExpect(status().isForbidden());
            mockMvc.perform(as(mod,get(path))).andExpect(status().isForbidden());
            mockMvc.perform(as(admin,get(path))).andExpect(status().isOk());
        }
        mockMvc.perform(as(admin,get(url).param("page","-1"))).andExpect(status().isBadRequest());
        mockMvc.perform(as(admin,get(url).param("search","invalid reference"))).andExpect(status().isBadRequest());
        jdbcTemplate.update("DELETE FROM user_roles WHERE user_id=? AND role_id=(SELECT id FROM roles WHERE name='ROLE_ADMIN')",admin.id());
        mockMvc.perform(as(admin,get(url))).andExpect(status().isForbidden());
        mockMvc.perform(as(admin,get(url+"/PAYMENT/1"))).andExpect(status().isForbidden());
    }

    @Test
    void replayAfterLostResponseAndAmbiguousTransferKeepsOneWithdrawal() throws Exception {
        long user=registerVerifiedUser("Reconnect").id(),bank=setup(user),actor=admin();
        var before=java.time.Instant.now().minusSeconds(5);
        var request=new WalletService.Request(bank,125000,UUID.randomUUID());
        service.request(user,request);
        long id=queries.member(user,0).withdrawals().getFirst().id();
        move(actor,id,"PROCESSING");
        move(actor,id,"REVIEW_REQUIRED");
        service.request(user,request);
        assertThat(queries.member(user,0).withdrawals()).hasSize(1);
        var review=audit.report(actor,"W-"+id,FinanceAudit.Filter.FOLLOW_UP,0);
        assertThat(review.pending()).isOne();
        assertThat(review.alerts()).isZero();
        assertThat(queries.member(user,0).balance().held()).isEqualTo(125000);
        move(actor,id,"COMPLETED");
        assertThatThrownBy(() -> move(actor,id,"COMPLETED")).isInstanceOf(ApiException.class);
        var paid=audit.report(actor,"SIM-TEST-"+id,FinanceAudit.Filter.ALL,0);
        assertThat(paid.alerts()).isZero();
        assertThat(paid.rows().getFirst().actual()).isEqualTo(125000);
        var history=audit.timeline(actor,FinanceAudit.Source.WITHDRAWAL,id,0);
        assertThat(history).hasSize(4);
        var after=java.time.Instant.now().plusSeconds(5);
        assertThat(paid.rows().getFirst().updatedAt()).isBetween(before,after);
        assertThat(history.getFirst().at()).isEqualTo(paid.rows().getFirst().updatedAt());
        assertThat(queries.member(user,0).withdrawals().getFirst().created()).isBetween(before,after);
        assertThat(queries.member(user,0).events().getFirst().created()).isBetween(before,after);
        assertThat(audit.report(actor,"U-"+user,FinanceAudit.Filter.ALERT,0).rows()).isEmpty();
        assertThat(queries.member(user,0).balance().available()).isEqualTo(375000);
    }

    @Test
    void frozenAccountCannotUseWalletOrAuditAndOrderDriftIsVisible() throws Exception {
        long user=registerVerifiedUser("DisabledWallet").id(),bank=setup(user),actor=admin();
        long id=order(user,bank,100000);
        jdbcTemplate.update("UPDATE users SET is_active=0 WHERE id IN (?,?)",user,actor);
        assertThatThrownBy(() -> service.cancel(user,id)).isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> audit.report(actor,"",FinanceAudit.Filter.ALL,0)).isInstanceOf(ApiException.class);
        jdbcTemplate.update("UPDATE users SET is_active=1 WHERE id IN (?,?)",user,actor);
        try {
            jdbcTemplate.update("UPDATE sim_withdrawals SET amount=99000 WHERE id=?",id);
            var result=audit.report(actor,"W-"+id,FinanceAudit.Filter.ALERT,0);
            assertThat(result.alerts()).isOne();
            assertThat(result.rows().getFirst().issue()).isEqualTo("AMOUNT");
            assertThat(queries.member(user,0).balance().held()).isEqualTo(100000);
        } finally {
            jdbcTemplate.update("UPDATE sim_withdrawals SET amount=100000 WHERE id=?",id);
        }
        service.cancel(user,id);
    }
}
