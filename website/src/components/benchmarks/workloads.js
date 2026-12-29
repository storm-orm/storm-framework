// Results from the reproducible suite: one tuned PostgreSQL 17 container over TCP, JMH,
// 5 forks, 5x3s measured iterations, single thread. Values are the median fork in us/op, with
// the fork range [fastest–slowest] in brackets (see the benchmark repository's methodology). Rows are same-session comparisons; the bare SELECT 1 baseline measured ~120 us
// on this runner.
export const LIBS = {
  jdbc: {name: 'JDBC', cls: 'jdbc'},
  storm: {name: 'Storm', cls: 'storm'},
  hibernate: {name: 'Hibernate', cls: ''},
  jooq: {name: 'jOOQ', cls: ''},
  exposed: {name: 'Exposed', cls: ''},
  exposedDao: {name: 'Exposed DAO', cls: ''},
  ktorm: {name: 'Ktorm', cls: ''},
  jimmer: {name: 'Jimmer', cls: ''},
};

export const WORKLOADS = [
  {
    id: 'singleRowById',
    title: 'Primary key lookup',
    desc: 'Load one visit by primary key. The purest round-trip test: one query, one row.',
    results: {jdbc: [170.6, 169.0, 171.6], storm: [176.5, 175.9, 178.4], jimmer: [185.9, 184.7, 186.8], hibernate: [188.9, 186.6, 192.6], jooq: [200.4, 199.3, 201.5], ktorm: [202.7, 201.9, 203.7], exposed: [339.4, 338.9, 343.8], exposedDao: [357.1, 355.9, 360.2]},
    mark: ['exposed', 'exposedDao'],
    note: '† Every read runs in a transaction, with a BEGIN and a COMMIT.',
  },
  {
    id: 'selectedColumns',
    title: 'Selected columns',
    desc: 'Three columns across three tables into a flat row type, one hundred rows.',
    results: {jdbc: [944.1, 939.3, 956.5], storm: [966.1, 963.1, 979.6], jimmer: [966.7, 965.5, 977.7], hibernate: [966.9, 958.5, 975.4], ktorm: [996.6, 990.2, 998.5], jooq: [997.9, 995.8, 1015.8], exposed: [1161.6, 1151.6, 1166.4], exposedDao: [1170.5, 1166.9, 1182.9]},
  },
  {
    id: 'dynamic',
    title: 'Dynamic query',
    desc: 'A filtered search assembled at runtime from a cycling set of optional predicates.',
    results: {jdbc: [738.7, 736.4, 747.8], hibernate: [756.1, 754.2, 762.2], storm: [762.0, 760.0, 764.3], jimmer: [769.2, 766.6, 781.5], ktorm: [773.8, 772.7, 777.9], jooq: [782.2, 775.7, 791.0], exposed: [940.7, 936.0, 947.3], exposedDao: [961.7, 955.4, 966.9]},
  },
  {
    id: 'multiStatement',
    title: 'Create then amend',
    desc: 'Insert a visit, then amend it by its generated key, in one transaction.',
    results: {jdbc: [589.1, 588.2, 595.3], storm: [620.6, 617.2, 623.1], hibernate: [624.6, 622.6, 626.1], exposed: [628.0, 626.4, 637.5], ktorm: [646.0, 640.3, 649.2], jimmer: [647.8, 644.5, 654.3], exposedDao: [675.9, 672.7, 682.9], jooq: [780.4, 777.3, 784.8]},
  },
  {
    id: 'updateById',
    title: 'Read, modify, update',
    desc: 'Read one owner, change one field, persist atomically with one UPDATE.',
    results: {jdbc: [512.1, 510.4, 516.0], storm: [531.5, 531.4, 536.4], exposed: [538.0, 537.4, 545.7], hibernate: [547.7, 546.6, 548.7], jimmer: [554.8, 549.9, 556.2], ktorm: [562.7, 558.8, 568.1], exposedDao: [565.5, 563.6, 575.4], jooq: [696.6, 695.4, 705.0]},
  },
  {
    id: 'graphInsert',
    title: 'Graph insert',
    desc: 'Write 20 owner-to-pet-to-visit graphs, generated keys threaded level to level.',
    results: {jdbc: [2423.4, 2409.3, 2465.4], storm: [2644.3, 2635.2, 2680.5], ktorm: [2719.5, 2678.2, 2790.5], exposed: [2749.4, 2735.7, 2779.3], exposedDao: [2831.3, 2801.5, 2854.2], jooq: [2862.8, 2856.7, 2882.7], hibernate: [3868.0, 3849.0, 3925.6], jimmer: [3886.9, 3873.6, 3890.2]},
  },
  {
    id: 'batchInsert',
    title: 'Batch insert',
    desc: 'Insert 100 visits atomically and fetch their database-generated keys.',
    results: {jdbc: [3319.0, 3296.8, 3356.9], storm: [3475.4, 3443.6, 3527.6], ktorm: [3557.0, 3540.2, 3625.7], exposed: [3698.9, 3677.7, 3729.2], jooq: [3725.1, 3687.6, 3748.5], hibernate: [6039.4, 6000.4, 6105.3], jimmer: [6046.5, 6043.5, 6078.6], exposedDao: [6911.0, 6868.2, 6940.4]},
  },
  {
    id: 'keyset',
    title: 'Keyset pagination',
    desc: 'One page of 20 rows by keyset (seek) pagination, object graph materialized.',
    results: {jdbc: [382.0, 380.7, 383.5], storm: [437.2, 435.6, 440.1], hibernate: [478.4, 476.3, 480.0], jooq: [489.8, 484.0, 498.4], exposed: [603.1, 599.6, 604.8], jimmer: [865.5, 864.6, 870.9], exposedDao: [909.2, 904.1, 927.7], ktorm: [1012.3, 1008.2, 1032.0]},
  },
  {
    id: 'joinWithMapping10',
    title: 'Three-table join · 10 rows',
    desc: 'Load pets with owner and city hydrated through a single three-table join.',
    results: {jdbc: [633.9, 619.7, 637.2], jimmer: [657.9, 656.9, 665.1], storm: [659.8, 649.7, 663.0], hibernate: [689.7, 679.0, 692.6], jooq: [729.3, 728.1, 739.9], ktorm: [792.7, 788.7, 818.1], exposedDao: [815.6, 805.9, 822.2], exposed: [861.7, 854.0, 864.5]},
  },
  {
    id: 'joinWithMapping100',
    title: 'Three-table join · 100 rows',
    desc: 'The same join at 100 rows. Hydration cost starts to separate the field.',
    results: {jdbc: [726.2, 719.3, 730.5], jimmer: [805.1, 799.1, 814.0], storm: [806.8, 791.4, 814.6], jooq: [981.9, 968.0, 986.4], hibernate: [1035.6, 1022.2, 1040.7], exposed: [1060.9, 1042.9, 1067.5], ktorm: [1233.8, 1224.1, 1278.9], exposedDao: [1457.5, 1440.5, 1466.7]},
  },
  {
    id: 'joinWithMapping1000',
    title: 'Three-table join · 1,000 rows',
    desc: 'The same join at 1,000 rows. Row mapping now dominates the round trip.',
    results: {jdbc: [2391.7, 2379.9, 2399.8], storm: [2806.0, 2791.5, 2825.9], jimmer: [2914.9, 2905.4, 2946.7], exposed: [3738.2, 3655.5, 3779.3], jooq: [4483.7, 4447.6, 4494.5], hibernate: [4983.9, 4934.1, 5011.8], exposedDao: [5871.3, 5810.5, 5919.3], ktorm: [6780.0, 6713.7, 6837.6]},
  },
  {
    id: 'objectGraph',
    title: 'Object graph',
    desc: 'Load the owners of a city, each with their list of pets, grouped one-to-many.',
    results: {jdbc: [606.5, 603.6, 615.3], storm: [693.9, 692.6, 700.0], jooq: [866.4, 860.9, 868.7], exposedDao: [1284.6, 1282.9, 1286.7], hibernate: [1318.9, 1307.0, 1348.0], exposed: [1374.9, 1372.3, 1388.2], jimmer: [1533.7, 1527.1, 1553.8], ktorm: [1914.8, 1894.3, 1932.0]},
  },
  {
    id: 'manyToMany',
    title: 'Many-to-many',
    desc: 'Load the vets of a city, each with their list of specialties, through a coupling table.',
    results: {jdbc: [434.4, 422.1, 437.5], storm: [464.8, 463.0, 465.6], hibernate: [543.2, 540.1, 546.9], exposed: [705.1, 699.1, 712.3], ktorm: [760.7, 745.4, 768.7], exposedDao: [925.8, 915.0, 927.9], jooq: [1428.5, 1425.7, 1456.0], jimmer: [1522.7, 1516.3, 1536.4]},
  },
];
