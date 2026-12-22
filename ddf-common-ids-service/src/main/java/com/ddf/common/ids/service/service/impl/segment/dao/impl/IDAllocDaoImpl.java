package com.ddf.common.ids.service.service.impl.segment.dao.impl;

import com.ddf.common.ids.service.service.impl.segment.dao.IDAllocDao;
import com.ddf.common.ids.service.service.impl.segment.dao.IDAllocMapper;
import com.ddf.common.ids.service.service.impl.segment.model.LeafAlloc;
import java.util.List;
import javax.sql.DataSource;
import org.apache.ibatis.mapping.Environment;
import org.apache.ibatis.session.Configuration;
import org.apache.ibatis.session.SqlSession;
import org.apache.ibatis.session.SqlSessionFactory;
import org.apache.ibatis.session.SqlSessionFactoryBuilder;
import org.apache.ibatis.transaction.TransactionFactory;
import org.apache.ibatis.transaction.jdbc.JdbcTransactionFactory;

/**
 * 基于独立 MyBatis {@link SqlSessionFactory} 的 Leaf 号段数据访问实现，复用应用 Spring {@link DataSource}。
 *
 * @author Snowball
 * @version 1.0
 */
public class IDAllocDaoImpl implements IDAllocDao {
    SqlSessionFactory sqlSessionFactory;

    public IDAllocDaoImpl(DataSource dataSource) {
        TransactionFactory transactionFactory = new JdbcTransactionFactory();
        Environment environment = new Environment("development", transactionFactory, dataSource);
        Configuration configuration = new Configuration(environment);
        configuration.addMapper(IDAllocMapper.class);
        sqlSessionFactory = new SqlSessionFactoryBuilder().build(configuration);
    }

    @Override
    public List<LeafAlloc> getAllLeafAllocs() {
        try (SqlSession sqlSession = sqlSessionFactory.openSession(false)) {
            return sqlSession.getMapper(IDAllocMapper.class).getAllLeafAllocs();
        }
    }

    /**
     * @param tag 参数
     */
    @Override
    public LeafAlloc updateMaxIdAndGetLeafAlloc(String tag) {
        try (SqlSession sqlSession = sqlSessionFactory.openSession()) {
            IDAllocMapper mapper = sqlSession.getMapper(IDAllocMapper.class);
            mapper.updateMaxId(tag);
            LeafAlloc result = mapper.getLeafAlloc(tag);
            sqlSession.commit();
            return result;
        }
    }

    /**
     * @param leafAlloc 参数
     */
    @Override
    public LeafAlloc updateMaxIdByCustomStepAndGetLeafAlloc(LeafAlloc leafAlloc) {
        try (SqlSession sqlSession = sqlSessionFactory.openSession()) {
            IDAllocMapper mapper = sqlSession.getMapper(IDAllocMapper.class);
            mapper.updateMaxIdByCustomStep(leafAlloc);
            LeafAlloc result = mapper.getLeafAlloc(leafAlloc.getKey());
            sqlSession.commit();
            return result;
        }
    }

    @Override
    public List<String> getAllTags() {
        try (SqlSession sqlSession = sqlSessionFactory.openSession(false)) {
            return sqlSession.getMapper(IDAllocMapper.class).getAllTags();
        }
    }
}
