package com.studentpg.modules.search.service;

import com.studentpg.modules.owner.entity.Owner;
import com.studentpg.modules.owner.entity.VerificationStatus;
import com.studentpg.modules.owner.repository.OwnerRepository;
import com.studentpg.modules.pg.entity.PG;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.mongodb.UncategorizedMongoDbException;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Query;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class SearchServiceFallbackTest {

    @Mock
    private MongoTemplate mongoTemplate;

    @Mock
    private OwnerRepository ownerRepository;

    @InjectMocks
    private SearchService searchService;

    private Owner verifiedOwner(String id) {
        Owner owner = new Owner();
        owner.setId(id);
        owner.setVerificationStatus(VerificationStatus.VERIFIED);
        owner.setActive(true);
        return owner;
    }

    @Test
    void fallsBackToEscapedRegexWhenTextIndexIsMissing() {
        when(ownerRepository.findByVerificationStatusAndActiveTrue(VerificationStatus.VERIFIED))
                .thenReturn(List.of(verifiedOwner("owner-1")));

        PG pg = new PG();
        pg.setId("pg-1");
        pg.setPgName("MP Nagar Horizon Boys PG");

        when(mongoTemplate.find(any(Query.class), eq(PG.class)))
                .thenThrow(new UncategorizedMongoDbException(
                        "Command failed with error 27 (IndexNotFound): 'text index required for $text query'",
                        new RuntimeException("text index required")
                ))
                .thenReturn(List.of(pg));

        Page<PG> page = searchService.searchWithFilters(
                "MP+Nagar", "Bhopal", null, null, null, null,
                null, null, null, null, null, null, null,
                PageRequest.of(0, 10)
        );

        assertThat(page.getContent()).hasSize(1);
        assertThat(page.getContent().get(0).getPgName()).isEqualTo("MP Nagar Horizon Boys PG");

        ArgumentCaptor<Query> queryCaptor = ArgumentCaptor.forClass(Query.class);
        verify(mongoTemplate, times(2)).find(queryCaptor.capture(), eq(PG.class));
        org.bson.Document fallbackQueryDoc = queryCaptor.getAllValues().get(1).getQueryObject();
        assertThat(fallbackQueryDoc.toString()).contains("approvalStatus");
        assertThat(fallbackQueryDoc.toString()).contains("APPROVED");
        assertThat(fallbackQueryDoc.toString()).contains("published");
        assertThat(fallbackQueryDoc.toString()).contains("ownerId");
        assertThat(fallbackQueryDoc.toString()).contains("\\QMP+Nagar\\E");
    }

    @Test
    void handlesMultiWordFallbackQueriesWithoutNullCriteriaCollision() {
        when(ownerRepository.findByVerificationStatusAndActiveTrue(VerificationStatus.VERIFIED))
                .thenReturn(List.of(verifiedOwner("owner-1")));

        PG pg = new PG();
        pg.setId("pg-2");
        pg.setPgName("MP Nagar Scholar Stay");

        when(mongoTemplate.find(any(Query.class), eq(PG.class)))
                .thenThrow(new UncategorizedMongoDbException(
                        "Command failed with error 27 (IndexNotFound): 'text index required for $text query'",
                        new RuntimeException("text index required")
                ))
                .thenReturn(List.of(pg));

        Page<PG> page = searchService.searchWithFilters(
                "MP Nagar", "Bhopal", null, null, null, null,
                null, null, null, null, "Single", null, null,
                PageRequest.of(0, 10)
        );

        assertThat(page.getContent()).hasSize(1);
        ArgumentCaptor<Query> queryCaptor = ArgumentCaptor.forClass(Query.class);
        verify(mongoTemplate, times(2)).find(queryCaptor.capture(), eq(PG.class));
        org.bson.Document fallbackQueryDoc = queryCaptor.getAllValues().get(1).getQueryObject();
        assertThat(fallbackQueryDoc.containsKey("$and")).isTrue();
        assertThat(fallbackQueryDoc.toString()).contains("\\QMP\\E");
        assertThat(fallbackQueryDoc.toString()).contains("\\QNagar\\E");
        assertThat(fallbackQueryDoc.toString()).contains("SINGLE");
    }

    @Test
    void rethrowsUnrelatedMongoExceptions() {
        when(ownerRepository.findByVerificationStatusAndActiveTrue(VerificationStatus.VERIFIED))
                .thenReturn(List.of(verifiedOwner("owner-1")));

        when(mongoTemplate.find(any(Query.class), eq(PG.class)))
                .thenThrow(new UncategorizedMongoDbException("Connection refused", new RuntimeException("socket timeout")));

        assertThatThrownBy(() -> searchService.searchWithFilters(
                "MP Nagar", "Bhopal", null, null, null, null,
                null, null, null, null, null, null, null,
                PageRequest.of(0, 10)
        )).isInstanceOf(UncategorizedMongoDbException.class)
                .hasMessageContaining("Connection refused");
    }

    @Test
    void blocksUnsafeNoSqlOperatorsBeforeQueryingMongo() {
        Page<PG> page = searchService.searchWithFilters(
                "{\"$ne\":\"\"}", "Bhopal", null, null, null, null,
                null, null, null, null, null, null, null,
                PageRequest.of(0, 10)
        );

        assertThat(page).isEmpty();
        verify(mongoTemplate, times(0)).find(any(Query.class), eq(PG.class));
    }
}
