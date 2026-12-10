package dev.rota.knowledge;

import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import dev.rota.application.IngestKnowledge;
import dev.rota.application.KnowledgeStore;
import dev.rota.application.PolicySource;
import dev.rota.application.SearchKnowledge;
import org.springframework.ai.document.MetadataMode;
import org.springframework.ai.transformers.TransformersEmbeddingModel;
import org.springframework.ai.vectorstore.pgvector.PgVectorStore;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;

import java.nio.file.Path;

/**
 * RAG knowledge base (P24, ADR 0012), only under Spring profile {@code rag}. Wired by hand like P10-P15, with
 * Spring AI library classes and no Spring AI starter (so nothing is auto-configured in other profiles).
 * <ul>
 *   <li>Embeddings: {@link TransformersEmbeddingModel}, local ONNX all-MiniLM-L6-v2 (384 dimensions) from
 *       target/models/ (scripts/fetch-model.ps1, SHA-256 pinned in VERSIONS.md). No external AI API, no key.</li>
 *   <li>Vectors: {@link PgVectorStore} on a separate PostgreSQL + pgvector instance (platform/compose/vector.yml,
 *       127.0.0.1:5433), own connection pool. Not exposed as a DataSource bean, so it never competes with the
 *       roster database of profile postgres.</li>
 * </ul>
 * Properties (application-rag.properties): {@code rota.knowledge.jdbc-url}, {@code .username}, {@code .password},
 * {@code .model-dir} [blank = target/models/all-MiniLM-L6-v2 found upwards], {@code .policies-dir}
 * [blank = fixtures/policies found upwards].
 */
@Configuration(proxyBeanMethods = false)
@Profile("rag")
public class KnowledgeConfiguration {

    /** all-MiniLM-L6-v2 sentence embeddings. */
    static final int DIMENSIONS = 384;
    static final String TABLE = "rota_knowledge";

    @Bean(destroyMethod = "close")
    KnowledgeDatabase knowledgeDatabase(@Value("${rota.knowledge.jdbc-url}") String url,
                                        @Value("${rota.knowledge.username}") String username,
                                        @Value("${rota.knowledge.password:}") String password) {
        HikariConfig config = new HikariConfig();
        config.setPoolName("rota-knowledge");
        config.setJdbcUrl(url);
        config.setUsername(username);
        config.setPassword(password);
        config.setMaximumPoolSize(4);
        return new KnowledgeDatabase(new HikariDataSource(config));
    }

    /** Spring calls afterPropertiesSet() (it is an InitializingBean): loads the tokenizer and the ONNX model. */
    @Bean
    TransformersEmbeddingModel knowledgeEmbeddingModel(@Value("${rota.knowledge.model-dir:}") String modelDir) {
        Path dir = RepoFiles.locate(modelDir, "target/models/all-MiniLM-L6-v2", "model.onnx");
        TransformersEmbeddingModel model = new TransformersEmbeddingModel(MetadataMode.NONE);
        model.setTokenizerResource(dir.resolve("tokenizer.json").toUri().toString());
        model.setModelResource(dir.resolve("model.onnx").toUri().toString());
        model.setResourceCacheDirectory(dir.resolve(".cache").toString());
        return model;
    }

    @Bean
    KnowledgeStore pgVectorKnowledgeStore(KnowledgeDatabase knowledgeDatabase, TransformersEmbeddingModel knowledgeEmbeddingModel)
            throws Exception {
        PgVectorStore store = PgVectorStore.builder(new JdbcTemplate(knowledgeDatabase.dataSource()), knowledgeEmbeddingModel)
                .dimensions(DIMENSIONS)
                .distanceType(PgVectorStore.PgDistanceType.COSINE_DISTANCE)
                .indexType(PgVectorStore.PgIndexType.HNSW)
                .schemaName("public")
                .vectorTableName(TABLE)
                .initializeSchema(true)
                .build();
        // Not a bean itself (only KnowledgeStore is): create the extension, table and index now.
        store.afterPropertiesSet();
        return new PgVectorKnowledgeStore(store);
    }

    @Bean
    PolicySource policyFiles(@Value("${rota.knowledge.policies-dir:}") String policiesDir) {
        return new PolicyFiles(PolicyFiles.locate(policiesDir));
    }

    @Bean
    IngestKnowledge ingestKnowledge(PolicySource policyFiles, KnowledgeStore pgVectorKnowledgeStore) {
        return new IngestKnowledge(policyFiles, pgVectorKnowledgeStore);
    }

    @Bean
    SearchKnowledge searchKnowledge(KnowledgeStore pgVectorKnowledgeStore) {
        return new SearchKnowledge(pgVectorKnowledgeStore);
    }

    /** The pgvector connection pool, closed with the context. Deliberately not a DataSource bean. */
    public record KnowledgeDatabase(HikariDataSource dataSource) implements AutoCloseable {

        @Override
        public void close() {
            dataSource.close();
        }
    }
}
